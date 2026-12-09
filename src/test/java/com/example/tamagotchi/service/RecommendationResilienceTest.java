package com.example.tamagotchi.service;

import com.example.tamagotchi.api.ApiExceptionHandler;
import com.example.tamagotchi.api.PetController;
import com.example.tamagotchi.api.PetRecommendationController;
import com.example.tamagotchi.config.OAuthSecurityConfig;
import com.example.tamagotchi.config.RecommendationSettings;
import com.example.tamagotchi.domain.PetEntity;
import com.example.tamagotchi.repository.PetRepository;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

@SpringJUnitWebConfig(RecommendationResilienceTest.TestConfig.class)
@TestPropertySource(properties = {
        "app.recommendation-protection.window-size=10", "app.recommendation-protection.minimum-calls=5",
        "app.recommendation-protection.failure-threshold=50", "app.recommendation-protection.open-wait=2s",
        "app.recommendation-protection.half-open-calls=2", "app.recommendation-protection.max-concurrent-calls=4"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RecommendationResilienceTest {
    private static final UUID PET_ID = UUID.fromString("082765ae-bfb8-45d7-8cb7-a1ab6d690dec");
    private static final String PET_PATH = "/api/pets/" + PET_ID;
    private static final String RECOMMENDATION_PATH = PET_PATH + "/recommendation";

    @Autowired private WebApplicationContext context;
    @Autowired private PetRepository pets;
    @Autowired private Downstream downstream;
    @Autowired private PrometheusMeterRegistry meters;
    @Autowired private RecommendationClient client;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
        PetEntity pet = new PetEntity(PET_ID, "Моти", "кот");
        when(pets.findById(PET_ID)).thenReturn(Optional.of(pet));
        when(pets.findAll()).thenReturn(List.of(pet));
    }

    @Test
    void returnsPartialResultsDuringOutageAndRecoversAfterTwoProbes() throws Exception {
        recommendations().andExpect(status().isOk()).andExpect(jsonPath("$.degraded").value(false))
                .andExpect(jsonPath("$.reason").value(nullValue()));
        state("closed");

        downstream.status = 503;
        for (int request = 0; request < 4; request++) {
            degraded(recommendations(), "DEPENDENCY_UNAVAILABLE");
        }
        state("open");
        assertEquals(9, downstream.calls.get(), "baseline GET plus four logical failures with two attempts each");
        degraded(recommendations(), "CIRCUIT_OPEN");
        assertEquals(9, downstream.calls.get());

        mvc.perform(get(PET_PATH).with(role("PLAYER"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Моти"));
        mvc.perform(get("/api/pets").with(role("PLAYER"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(PET_ID.toString()));
        mvc.perform(get(RECOMMENDATION_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(RECOMMENDATION_PATH).with(role("PLAYER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/pets/invalid-uuid/recommendation").with(role("READER")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/pets/{id}/recommendation", UUID.randomUUID()).with(role("READER")))
                .andExpect(status().isNotFound());
        assertEquals(9, downstream.calls.get());

        downstream.status = 200;
        Thread.sleep(Duration.ofSeconds(2));
        state("open");
        recommendations().andExpect(jsonPath("$.recommendations[0]").value("Play"));
        state("half_open");
        recommendations().andExpect(jsonPath("$.degraded").value(false));
        state("closed");
        assertEquals(11, downstream.calls.get());
        assertEquals(4, count("pet.recommendation.results", "outcome", "DEPENDENCY_UNAVAILABLE"));
        assertEquals(1, count("pet.recommendation.results", "outcome", "CIRCUIT_OPEN"));
        assertEquals(3, count("pet.recommendation.results", "outcome", "success"));
        transition("CLOSED", "OPEN");
        transition("OPEN", "HALF_OPEN");
        transition("HALF_OPEN", "CLOSED");
        assertTrue(meters.scrape().contains("pet_recommendation_breaker_state{state=\"closed\"} 1.0"));
    }

    @Test
    void capsConcurrentRecommendationsWhilePetListRemainsAvailable() throws Exception {
        downstream.started = new CountDownLatch(4);
        downstream.release = new CountDownLatch(1);
        try (var callers = Executors.newFixedThreadPool(4)) {
            List<Future<ResultActions>> inFlight = IntStream.range(0, 4)
                    .mapToObj(index -> callers.submit(this::recommendations)).toList();
            try {
                assertTrue(downstream.started.await(2, TimeUnit.SECONDS));
                assertEquals(0, meters.get("pet.recommendation.bulkhead.available").gauge().value());
                degraded(recommendations(), "CAPACITY_LIMIT");
                mvc.perform(get("/api/pets").with(role("PLAYER"))).andExpect(status().isOk());
                assertEquals(4, downstream.calls.get());
            } finally {
                downstream.release.countDown();
            }
            for (Future<ResultActions> request : inFlight) {
                request.get(3, TimeUnit.SECONDS).andExpect(jsonPath("$.degraded").value(false));
            }
        }
        assertEquals(4, meters.get("pet.recommendation.bulkhead.available").gauge().value());
        assertEquals(1, count("pet.recommendation.results", "outcome", "CAPACITY_LIMIT"));
        state("closed");
    }

    @Test
    void propagatesDownstreamAuthorizationErrorsAndExcludesThemFromBreakerWindow() throws Exception {
        downstream.status = 403;
        for (int request = 0; request < 5; request++) {
            assertThrows(HttpClientErrorException.Forbidden.class, () -> client.recommendations(PET_ID));
        }
        assertEquals(5, downstream.calls.get());
        assertEquals(0, count("pet.recommendation.results", "outcome", "success"));
        assertEquals(0, count("pet.recommendation.results", "outcome", "DEPENDENCY_UNAVAILABLE"));
        state("closed");

        downstream.status = 503;
        for (int failures = 1; failures <= 5; failures++) {
            degraded(recommendations(), "DEPENDENCY_UNAVAILABLE");
            state(failures < 5 ? "closed" : "open");
        }
        assertEquals(15, downstream.calls.get());
    }

    private ResultActions recommendations() throws Exception {
        return mvc.perform(get(RECOMMENDATION_PATH).with(role("READER")));
    }

    private static RequestPostProcessor role(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static void degraded(ResultActions response, String reason) throws Exception {
        response.andExpect(status().isOk()).andExpect(jsonPath("$.petId").value(PET_ID.toString()))
                .andExpect(jsonPath("$.recommendations").isEmpty()).andExpect(jsonPath("$.degraded").value(true))
                .andExpect(jsonPath("$.reason").value(reason));
    }

    private void state(String activeState) {
        for (String state : List.of("closed", "open", "half_open")) {
            assertEquals(state.equals(activeState) ? 1 : 0,
                    meters.get("pet.recommendation.breaker.state").tag("state", state).gauge().value(), state);
        }
    }

    private double count(String name, String tag, String value) {
        return meters.get(name).tag(tag, value).counter().count();
    }

    private void transition(String from, String to) {
        assertEquals(1, meters.get("pet.recommendation.breaker.transitions").tags("from", from, "to", to)
                .counter().count());
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({OAuthSecurityConfig.class, ApiExceptionHandler.class, PetController.class,
            PetRecommendationController.class, PetService.class, RecommendationClient.class,
            RecommendationRetry.class, RecommendationProtection.class})
    static class TestConfig {
        @Bean PetRepository petRepository() { return mock(PetRepository.class); }
        @Bean PetCreatedEvents petCreatedEvents() { return mock(PetCreatedEvents.class); }
        @Bean JwtDecoder jwtDecoder() { return mock(JwtDecoder.class); }
        @Bean Downstream downstream() throws IOException { return new Downstream(); }
        @Bean PrometheusMeterRegistry meterRegistry() { return new PrometheusMeterRegistry(PrometheusConfig.DEFAULT); }

        @Bean
        RecommendationSettings recommendationSettings(Downstream downstream) {
            return new RecommendationSettings("http://127.0.0.1:" + downstream.server.getAddress().getPort(),
                    Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofSeconds(8), Duration.ofMillis(100),
                    2, Duration.ZERO, Duration.ZERO, 0);
        }

        @Bean
        RestClient recommendationRestClient(RecommendationSettings settings) {
            var factory = new JdkClientHttpRequestFactory(
                    HttpClient.newBuilder().connectTimeout(settings.connectTimeout()).build());
            factory.setReadTimeout(settings.readTimeout());
            return RestClient.builder().baseUrl(settings.baseUrl()).requestFactory(factory).build();
        }
    }

    static class Downstream implements AutoCloseable {
        private final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        private final ExecutorService executor = Executors.newCachedThreadPool();
        private final AtomicInteger calls = new AtomicInteger();
        private volatile int status = 200;
        private volatile CountDownLatch started = new CountDownLatch(0);
        private volatile CountDownLatch release = new CountDownLatch(0);

        Downstream() throws IOException {
            server.setExecutor(executor);
            server.createContext("/internal/recommendations/" + PET_ID, exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    started.countDown();
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        exchange.sendResponseHeaders(504, -1);
                        return;
                    }
                    if (status != 200) {
                        exchange.sendResponseHeaders(status, -1);
                        return;
                    }
                    byte[] response = ("{\"petId\":\"%s\",\"recommendations\":[\"Play\"]}".formatted(PET_ID))
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, response.length);
                    exchange.getResponseBody().write(response);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }
}

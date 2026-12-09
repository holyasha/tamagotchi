package com.example.tamagotchi.service;

import com.example.tamagotchi.api.PetRecommendationResponse;
import com.example.tamagotchi.api.PetRecommendationResponse.Reason;
import com.example.tamagotchi.config.RecommendationProtectionSettings;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@Component
@Profile("!session-auth")
@EnableConfigurationProperties(RecommendationProtectionSettings.class)
public class RecommendationProtection {
    private static final Logger log = LoggerFactory.getLogger(RecommendationProtection.class);
    private static final String METRIC_PREFIX = "pet.recommendation.";

    private final RecommendationRetry retry;
    private final CircuitBreaker breaker;
    private final Bulkhead bulkhead;
    private final Counter successes;
    private final Map<Reason, Counter> degradations = new EnumMap<>(Reason.class);

    public RecommendationProtection(RecommendationRetry retry, RecommendationProtectionSettings settings,
            MeterRegistry meters) {
        this.retry = retry;
        breaker = CircuitBreaker.of("recommendation", CircuitBreakerConfig.custom()
                .slidingWindow(settings.windowSize(), settings.minimumCalls(),
                        CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .failureRateThreshold(settings.failureThreshold())
                .waitDurationInOpenState(settings.openWait())
                .permittedNumberOfCallsInHalfOpenState(settings.halfOpenCalls())
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                .ignoreException(failure -> dependencyReason(failure) == null)
                .build());
        bulkhead = Bulkhead.of("recommendation", BulkheadConfig.custom()
                .maxConcurrentCalls(settings.maxConcurrentCalls())
                .maxWaitDuration(Duration.ZERO)
                .build());

        successes = meters.counter(METRIC_PREFIX + "results", "outcome", "success");
        for (Reason reason : Reason.values()) {
            degradations.put(reason, meters.counter(METRIC_PREFIX + "results", "outcome", reason.name()));
        }
        for (var state : List.of(CircuitBreaker.State.CLOSED, CircuitBreaker.State.OPEN, CircuitBreaker.State.HALF_OPEN)) {
            Gauge.builder(METRIC_PREFIX + "breaker.state", breaker, value -> value.getState() == state ? 1 : 0)
                    .tag("state", state.name().toLowerCase(Locale.ROOT)).register(meters);
        }
        Gauge.builder(METRIC_PREFIX + "bulkhead.available", bulkhead,
                value -> value.getMetrics().getAvailableConcurrentCalls()).register(meters);
        breaker.getEventPublisher().onStateTransition(event -> {
            var transition = event.getStateTransition();
            meters.counter(METRIC_PREFIX + "breaker.transitions", "from", transition.getFromState().name(),
                    "to", transition.getToState().name()).increment();
            log.atInfo().addKeyValue("event", "recommendation.breaker.transition")
                    .addKeyValue("from", transition.getFromState()).addKeyValue("to", transition.getToState())
                    .log("Изменилось состояние защиты рекомендаций");
        });
    }

    public PetRecommendationResponse execute(UUID petId, Supplier<List<String>> request) {
        try {
            List<String> recommendations = bulkhead.executeSupplier(() ->
                    breaker.executeSupplier(() -> retry.execute(request)));
            successes.increment();
            return new PetRecommendationResponse(petId, recommendations, false, null);
        } catch (RuntimeException failure) {
            Reason reason = switch (failure) {
                case BulkheadFullException ignored -> Reason.CAPACITY_LIMIT;
                case CallNotPermittedException ignored -> Reason.CIRCUIT_OPEN;
                default -> dependencyReason(failure);
            };
            if (reason == null) {
                throw failure;
            }
            degradations.get(reason).increment();
            return new PetRecommendationResponse(petId, List.of(), true, reason);
        }
    }

    private static Reason dependencyReason(Throwable failure) {
        if (failure instanceof TimeBudget.Exhausted) {
            return Reason.BUDGET_EXHAUSTED;
        }
        if (failure instanceof RestClientResponseException response
                && (response.getStatusCode().is5xxServerError() || response.getStatusCode().value() == 429)) {
            return Reason.DEPENDENCY_UNAVAILABLE;
        }
        if (failure instanceof ResourceAccessException && HttpFailures.retryable(failure)) {
            return HttpFailures.isTimeout(failure) ? Reason.DEPENDENCY_TIMEOUT : Reason.DEPENDENCY_UNAVAILABLE;
        }
        return null;
    }
}

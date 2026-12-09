package com.example.tamagotchi.audit;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class PetAuditIntegrationTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.6-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private PetCreatedListener listener;
    @Autowired private JdbcClient jdbc;

    @Test
    void handlesConcurrentDuplicatesAndAcceptsAnOptionalField() throws Exception {
        UUID id = UUID.randomUUID();
        Message message = event(id, "Моти");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { start.await(); listener.receive(message); return null; });
            var second = executor.submit(() -> { start.await(); listener.receive(message); return null; });
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertRows(id, 1);
    }

    @Test
    void releasesTheInboxKeyAfterAuditInsertRollsBack() {
        UUID id = UUID.randomUUID();
        Message message = event(id, "Reject audit row");
        jdbc.sql("""
                ALTER TABLE audit_entries ADD CONSTRAINT test_reject_audit
                CHECK ((payload -> 'data' ->> 'name') <> 'Reject audit row')
                """).update();
        try {
            assertThrows(DataIntegrityViolationException.class, () -> listener.receive(message));
            assertRows(id, 0);
        } finally {
            jdbc.sql("ALTER TABLE audit_entries DROP CONSTRAINT test_reject_audit").update();
        }
        listener.receive(message);
        assertRows(id, 1);
    }

    private void assertRows(UUID id, int expected) {
        assertEquals(expected, jdbc.sql("SELECT COUNT(*) FROM processed_messages WHERE event_id = :id")
                .param("id", id).query(Integer.class).single());
        assertEquals(expected, jdbc.sql("SELECT COUNT(*) FROM audit_entries WHERE event_id = :id")
                .param("id", id).query(Integer.class).single());
    }

    private static Message event(UUID id, String petName) {
        String body = """
                {"eventId":"%s","eventType":"pet.created.v1","occurredAt":"2026-01-01T00:00:00Z",
                 "data":{"petId":"%s","name":"%s","species":"кот","source":"test"}}
                """.formatted(id, UUID.randomUUID(), petName);
        var props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        return new Message(body.getBytes(StandardCharsets.UTF_8), props);
    }
}

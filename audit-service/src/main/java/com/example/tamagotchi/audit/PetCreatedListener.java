package com.example.tamagotchi.audit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Component
public class PetCreatedListener {
    private static final Logger log = LoggerFactory.getLogger(PetCreatedListener.class);

    private final JdbcClient jdbc;
    private final ObjectReader eventReader;
    private final Counter processed;
    private final Counter duplicates;

    public PetCreatedListener(JdbcClient jdbc, ObjectMapper json, MeterRegistry meters) {
        this.jdbc = jdbc;
        eventReader = json.readerFor(Event.class).without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        processed = meters.counter("pet.audit.events", "result", "processed");
        duplicates = meters.counter("pet.audit.events", "result", "duplicate");
    }

    @Transactional
    @RabbitListener(queues = AuditQueues.AUDIT)
    public void receive(Message message) {
        if (!MessageProperties.CONTENT_TYPE_JSON.equals(message.getMessageProperties().getContentType())
                || message.getBody().length > 65_536) {
            throw new IllegalArgumentException("Ожидается сообщение application/json до 64 КиБ");
        }
        Event event = eventReader.readValue(message.getBody());
        if (event == null || !AuditQueues.CREATED.equals(event.eventType()) || event.eventId() == null
                || event.occurredAt() == null || event.data() == null || !event.data().valid()) {
            throw new IllegalArgumentException("Некорректное событие pet.created.v1");
        }

        boolean firstDelivery = jdbc.sql("""
                INSERT INTO processed_messages(event_id) VALUES (:id) ON CONFLICT (event_id) DO NOTHING
                """).param("id", event.eventId()).update() == 1;
        if (firstDelivery) {
            jdbc.sql("""
                    INSERT INTO audit_entries(event_id, pet_id, event_type, occurred_at, payload)
                    VALUES (:id, :petId, :type, :occurredAt, CAST(:payload AS jsonb))
                    """)
                    .param("id", event.eventId()).param("petId", event.data().petId())
                    .param("type", event.eventType()).param("occurredAt", Timestamp.from(event.occurredAt()))
                    .param("payload", new String(message.getBody(), StandardCharsets.UTF_8)).update();
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                (firstDelivery ? processed : duplicates).increment();
                log.info("Audit event {}: {}", event.eventId(), firstDelivery ? "processed" : "duplicate");
            }
        });
    }

    private record Event(UUID eventId, String eventType, Instant occurredAt, PetData data) { }

    private record PetData(UUID petId, String name, String species) {
        boolean valid() {
            return petId != null && name != null && !name.isBlank() && name.length() <= 80
                    && species != null && !species.isBlank() && species.length() <= 80;
        }
    }
}

package com.example.tamagotchi.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "app.outbox.enabled", matchIfMissing = true)
public class PetOutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(PetOutboxRelay.class);

    private final JdbcClient jdbc;
    private final RabbitTemplate rabbit;
    private final TopicExchange exchange;
    private final Counter confirmed;
    private final Counter retry;

    public PetOutboxRelay(JdbcClient jdbc, RabbitTemplate rabbit, TopicExchange petEventsExchange,
            MeterRegistry meters) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
        this.exchange = petEventsExchange;
        confirmed = meters.counter("pet.outbox.publications", "result", "confirmed");
        retry = meters.counter("pet.outbox.publications", "result", "retry");
    }

    @Scheduled(fixedDelayString = "${app.outbox.fixed-delay:1s}")
    public void publishBatch() {
        for (int i = 0; i < 10 && !Thread.currentThread().isInterrupted(); i++) {
            Optional<Publication> item = claim();
            if (item.isEmpty()) {
                return;
            }
            if (!publish(item.get())) {
                return;
            }
        }
    }

    private Optional<Publication> claim() {
        // The claim commits before any broker I/O. An interrupted worker leaves a recoverable lease.
        return jdbc.sql("""
                WITH candidate AS (
                    SELECT event_id FROM outbox_events
                    WHERE published_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP
                    ORDER BY next_attempt_at, occurred_at, event_id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events o
                SET attempt_count = o.attempt_count + 1,
                    next_attempt_at = CURRENT_TIMESTAMP + INTERVAL '15 seconds'
                FROM candidate WHERE o.event_id = candidate.event_id
                RETURNING o.event_id, o.event_type, o.payload::text, o.attempt_count
                """)
                .query((row, index) -> new Publication(row.getObject(1, UUID.class), row.getString(2),
                        row.getString(3), row.getInt(4)))
                .optional();
    }

    private boolean publish(Publication item) {
        try {
            var properties = new MessageProperties();
            properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
            properties.setContentEncoding(StandardCharsets.UTF_8.name());
            properties.setMessageId(item.eventId().toString());
            properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            // CorrelationData identifies this attempt, while the message ID survives all retries.
            var correlation = new CorrelationData(UUID.randomUUID().toString());
            rabbit.send(exchange.getName(), item.routingKey(),
                    new Message(item.payload().getBytes(StandardCharsets.UTF_8), properties), correlation);
            var confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
            if (!confirm.ack() || correlation.getReturned() != null) {
                throw new IllegalStateException("Сообщение отклонено брокером или не попало в очередь");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception failure) {
            int delay = Math.min(30, 1 << Math.min(item.attemptCount() - 1, 5));
            jdbc.sql("""
                    UPDATE outbox_events SET next_attempt_at = CURRENT_TIMESTAMP + (:delay * INTERVAL '1 second')
                    WHERE event_id = :id AND attempt_count = :attempt AND published_at IS NULL
                    """)
                    .param("delay", delay).param("id", item.eventId()).param("attempt", item.attemptCount())
                    .update();
            retry.increment();
            log.warn("Outbox event {} will retry in {} s ({})", item.eventId(), delay, failure.getClass().getName());
            return false;
        }
        jdbc.sql("UPDATE outbox_events SET published_at = CURRENT_TIMESTAMP WHERE event_id = :id AND published_at IS NULL")
                .param("id", item.eventId()).update();
        confirmed.increment();
        return true;
    }

    private record Publication(UUID eventId, String routingKey, String payload, int attemptCount) { }
}

package com.example.tamagotchi.service;

import com.example.tamagotchi.domain.PetEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Component
public class PetCreatedEvents {
    private static final String PET_CREATED = "pet.created.v1";

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public PetCreatedEvents(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(PetEntity pet) {
        var event = new Event(UUID.randomUUID(), PET_CREATED, Instant.now(),
                new PetData(pet.getId(), pet.getName(), pet.getSpecies()));
        jdbc.sql("""
                INSERT INTO outbox_events(event_id, event_type, payload, occurred_at)
                VALUES (:id, :type, CAST(:payload AS jsonb), :occurredAt)
                """)
                .param("id", event.eventId())
                .param("type", event.eventType())
                .param("payload", json.writeValueAsString(event))
                .param("occurredAt", Timestamp.from(event.occurredAt()))
                .update();
    }

    private record Event(UUID eventId, String eventType, Instant occurredAt, PetData data) { }

    private record PetData(UUID petId, String name, String species) { }
}

package com.example.tamagotchi.service;

import com.example.tamagotchi.api.CreatePetRequest;
import com.example.tamagotchi.repository.PetRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "app.outbox.enabled=false")
class PetOutboxIntegrationTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.6-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private PetService pets;
    @Autowired private PetRepository repository;
    @Autowired private JdbcClient jdbc;

    @Test
    void storesThePetAndItsPendingEventInPostgres() {
        var pet = pets.createPet(new CreatePetRequest("  Моти  ", "  кот  "));
        var body = jdbc.sql("""
                SELECT payload -> 'data' ->> 'name' FROM outbox_events
                WHERE payload -> 'data' ->> 'petId' = :id AND event_type = 'pet.created.v1'
                  AND event_id::text = payload ->> 'eventId' AND published_at IS NULL
                """).param("id", pet.id().toString()).query(String.class).single();
        assertEquals("Моти", body);
        assertEquals("Моти", repository.findById(pet.id()).orElseThrow().getName());
    }

    @Test
    void rollsBackPetIfOutboxInsertFails() {
        jdbc.sql("ALTER TABLE outbox_events ADD CONSTRAINT test_reject_outbox CHECK (false) NOT VALID").update();
        try {
            assertThrows(DataIntegrityViolationException.class,
                    () -> pets.createPet(new CreatePetRequest("Rollback test pet", "кот")));
            assertFalse(repository.existsByName("Rollback test pet"));
        } finally {
            jdbc.sql("ALTER TABLE outbox_events DROP CONSTRAINT test_reject_outbox").update();
        }
    }
}

package com.example.tamagotchi.api;

import java.util.List;
import java.util.UUID;

public record PetRecommendationResponse(UUID petId, List<String> recommendations, boolean degraded, Reason reason) {
    public enum Reason {
        CIRCUIT_OPEN, CAPACITY_LIMIT, DEPENDENCY_TIMEOUT, DEPENDENCY_UNAVAILABLE, BUDGET_EXHAUSTED
    }
}

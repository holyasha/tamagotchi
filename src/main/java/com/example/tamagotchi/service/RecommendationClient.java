
package com.example.tamagotchi.service;

import com.example.tamagotchi.api.PetRecommendationResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.UUID;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

@Component
@Profile("!session-auth")
public class RecommendationClient {

    private final RestClient recommendationRestClient;
    private final RecommendationProtection protection;

    public RecommendationClient(
            RestClient recommendationRestClient,
            RecommendationProtection protection) {
        this.recommendationRestClient = recommendationRestClient;
        this.protection = protection;
    }

    public PetRecommendationResponse recommendations(UUID petId) {
        return protection.execute(petId, () -> fetch(petId));
    }

    private List<String> fetch(UUID petId) {
        Payload payload = recommendationRestClient.get()
                .uri("/internal/recommendations/{petId}", petId)
                .attributes(clientRegistrationId("recommendation"))
                .attributes(principal("tamagotchi-pet-service"))
                .retrieve()
                .body(Payload.class);
        if (payload == null || !petId.equals(payload.petId()) || payload.recommendations() == null) {
            throw new RestClientException("Некорректный ответ сервиса рекомендаций");
        }
        return payload.recommendations();
    }

    private record Payload(UUID petId, List<String> recommendations) { }
}

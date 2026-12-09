package com.example.tamagotchi.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("app.recommendation-protection")
public record RecommendationProtectionSettings(int windowSize, int minimumCalls, float failureThreshold,
        Duration openWait, int halfOpenCalls, int maxConcurrentCalls) {
    public RecommendationProtectionSettings {
        if (windowSize < 1 || minimumCalls < 1 || minimumCalls > windowSize
                || !Float.isFinite(failureThreshold) || failureThreshold <= 0 || failureThreshold > 100
                || openWait == null || openWait.isNegative() || openWait.isZero()
                || halfOpenCalls < 1 || maxConcurrentCalls < 1) {
            throw new IllegalArgumentException("Некорректные настройки защиты рекомендаций");
        }
    }
}

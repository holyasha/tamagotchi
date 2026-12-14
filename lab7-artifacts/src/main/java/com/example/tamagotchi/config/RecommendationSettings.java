package com.example.tamagotchi.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;

@ConfigurationProperties("app.recommendation")
public record RecommendationSettings(String baseUrl, Duration connectTimeout, Duration readTimeout,
        Duration budget, Duration reserve, int maxAttempts, Duration initialWait, Duration maxWait, double jitter) {
    public RecommendationSettings {
        if (baseUrl == null || connectTimeout == null || readTimeout == null || budget == null ||
                reserve == null || initialWait == null || maxWait == null ||
                connectTimeout.isZero() || connectTimeout.isNegative() || readTimeout.isZero() ||
                readTimeout.isNegative() || budget.isZero() || budget.isNegative() || reserve.isNegative() ||
                maxAttempts != 2 || maxWait.compareTo(initialWait) < 0 || jitter < 0 || jitter > 1)
            throw new IllegalArgumentException("Некорректные настройки повторов рекомендаций");
    }
    public Duration attemptAllowance() { return connectTimeout.plus(readTimeout); }
}

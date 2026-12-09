package com.example.tamagotchi.config;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class OutboxConfig {
    @Bean
    TopicExchange petEventsExchange() {
        return new TopicExchange("tamagotchi.events.v1", true, false);
    }
}

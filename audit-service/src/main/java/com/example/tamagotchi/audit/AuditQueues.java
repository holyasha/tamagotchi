package com.example.tamagotchi.audit;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AuditQueues {
    static final String CREATED = "pet.created.v1";
    static final String AUDIT = "tamagotchi.audit.v1";

    @Bean
    Declarables auditTopology() {
        var domain = new TopicExchange("tamagotchi.events.v1", true, false);
        var rejected = new DirectExchange("tamagotchi.events.dlx.v1", true, false);
        var queue = QueueBuilder.durable(AUDIT)
                .deadLetterExchange(rejected.getName()).deadLetterRoutingKey(CREATED).build();
        var dlq = QueueBuilder.durable("tamagotchi.audit.dlq.v1").build();
        return new Declarables(domain, rejected, queue, dlq,
                BindingBuilder.bind(queue).to(domain).with(CREATED),
                BindingBuilder.bind(dlq).to(rejected).with(CREATED));
    }
}

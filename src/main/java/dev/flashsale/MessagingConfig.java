package dev.flashsale;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.amqp.core.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MessagingConfig {
    static final String ORDERS = "flash.orders";
    static final String DEAD = "flash.dead";

    @Bean
    Declarables queues() {
        return new Declarables(QueueBuilder.durable(ORDERS).deadLetterExchange("")
                .deadLetterRoutingKey(DEAD).build(), QueueBuilder.durable(DEAD).build());
    }

    @Bean(destroyMethod = "shutdown")
    RedissonClient redisson(@Value("${spring.data.redis.host}") String host,
                            @Value("${spring.data.redis.port}") int port) {
        Config config = new Config();
        config.useSingleServer().setAddress("redis://" + host + ":" + port)
                .setConnectionMinimumIdleSize(2).setConnectionPoolSize(24);
        return Redisson.create(config);
    }
}


package io.github.rochona.deliveryworker.integration;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.time.Duration;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class DelayedRecoveryQueueIntegrationTest {

    private static final String RECOVERY_EXCHANGE = "notification.recovery.exchange";

    private static final String RECOVERY_QUEUE = "notification.recovery.queue";

    private static final String RECOVERY_ROUTING_KEY = "notification.recovery";

    private static final String MAIN_EXCHANGE = "notification.exchange";

    private static final String MAIN_QUEUE = "notification.delivery.queue";

    private static final String MAIN_ROUTING_KEY = "notification.delivery";

    @Container
    static final RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4-management");

    @Test
    void shouldDeadLetterExpiredRecoveryMessageToMainDeliveryQueue() {

        // Arrange: connect to RabbitMQ
        CachingConnectionFactory connectionFactory =
                new CachingConnectionFactory(rabbit.getHost(), rabbit.getAmqpPort());

        connectionFactory.setUsername(rabbit.getAdminUsername());
        connectionFactory.setPassword(rabbit.getAdminPassword());

        RabbitTemplate rabbitTemplate = new RabbitTemplate(connectionFactory);

        try {
            // Declare main exchange and queue
            DirectExchange mainExchange = new DirectExchange(MAIN_EXCHANGE, true, false);

            Queue mainQueue = QueueBuilder.durable(MAIN_QUEUE).build();

            Binding mainBinding = BindingBuilder.bind(mainQueue)
                            .to(mainExchange)
                            .with(MAIN_ROUTING_KEY);

            // Declare recovery exchange and queue
            DirectExchange recoveryExchange =
                    new DirectExchange(RECOVERY_EXCHANGE, true, false);

            Queue recoveryQueue =
                    QueueBuilder.durable(RECOVERY_QUEUE)
                            .deadLetterExchange(MAIN_EXCHANGE)
                            .deadLetterRoutingKey(MAIN_ROUTING_KEY)
                            .build();

            Binding recoveryBinding =
                    BindingBuilder.bind(recoveryQueue)
                            .to(recoveryExchange)
                            .with(RECOVERY_ROUTING_KEY);

            rabbitTemplate.execute(channel -> {
                channel.exchangeDeclare(
                        MAIN_EXCHANGE, "direct", true
                );
                channel.queueDeclare(MAIN_QUEUE, true, false, false, null);
                channel.queueBind(
                        MAIN_QUEUE, MAIN_EXCHANGE, MAIN_ROUTING_KEY
                );

                channel.exchangeDeclare(
                        RECOVERY_EXCHANGE, "direct", true
                );
                channel.queueDeclare(
                        RECOVERY_QUEUE,
                        true,
                        false,
                        false,
                        java.util.Map.of(
                                "x-dead-letter-exchange", MAIN_EXCHANGE,
                                "x-dead-letter-routing-key", MAIN_ROUTING_KEY
                        )
                );
                channel.queueBind(
                        RECOVERY_QUEUE,
                        RECOVERY_EXCHANGE,
                        RECOVERY_ROUTING_KEY
                );

                return null;
            });

            String messageBody = "101";

            // Act: publish recovery message with a 2-second TTL
            rabbitTemplate.convertAndSend(
                    RECOVERY_EXCHANGE,
                    RECOVERY_ROUTING_KEY,
                    messageBody,
                    message -> {
                        message.getMessageProperties()
                                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);

                        message.getMessageProperties()
                                .setExpiration("2000");

                        return message;
                    }
            );

            // Assert: message initially enters recovery queue
            await()
                    .atMost(Duration.ofSeconds(2))
                    .untilAsserted(() -> {
                        Integer count = rabbitTemplate.execute(
                                channel -> channel.queueDeclarePassive(
                                        RECOVERY_QUEUE
                                ).getMessageCount()
                        );

                        assertNotNull(count);
                        assertEquals(1, count);
                    });

            // Assert: message eventually reaches main delivery queue
            await()
                    .atMost(Duration.ofSeconds(8))
                    .untilAsserted(() -> {
                        Message received = rabbitTemplate.receive(MAIN_QUEUE);

                        assertNotNull(received);
                        assertEquals(
                                messageBody,
                                new String(received.getBody())
                        );
                    });

        } finally {
            rabbitTemplate.stop();
            connectionFactory.destroy();
        }
    }
}

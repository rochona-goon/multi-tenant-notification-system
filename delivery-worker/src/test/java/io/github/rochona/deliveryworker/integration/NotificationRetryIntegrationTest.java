package io.github.rochona.deliveryworker.integration;

import io.github.rochona.deliveryworker.notification.enums.NotificationChannel;
import io.github.rochona.deliveryworker.notification.enums.NotificationStatus;
import io.github.rochona.deliveryworker.notification.model.Notification;
import io.github.rochona.deliveryworker.notification.repository.NotificationRepository;
import io.github.rochona.deliveryworker.notification_attempt.enums.AttemptStatus;
import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        properties = {
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.rabbitmq.listener.simple.concurrency=1",
                "spring.rabbitmq.listener.simple.max-concurrency=1",
                "spring.mail.properties.mail.smtp.connectiontimeout=1000",
                "spring.mail.properties.mail.smtp.timeout=1000",
                "spring.mail.properties.mail.smtp.writetimeout=1000"
        }
)
@Testcontainers
@Import(NotificationRetryIntegrationTest.TestRabbitTopology.class)
public class NotificationRetryIntegrationTest {

    private static final int UNAVAILABLE_SMTP_PORT = findUnusedPort();

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4-management");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);

        registry.add("spring.rabbitmq.host", rabbit::getHost);
        registry.add("spring.rabbitmq.port", rabbit::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbit::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbit::getAdminPassword);

        registry.add("spring.mail.host", () -> "localhost");
        registry.add("spring.mail.port", () -> UNAVAILABLE_SMTP_PORT);
        registry.add("spring.mail.properties.mail.smtp.auth", () -> false);
        registry.add("spring.mail.properties.mail.smtp.starttls.enable", () -> false);
    }

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationAttemptRepository notificationAttemptRepository;

    @Autowired
    private RabbitTemplate rabbitTemplate;


    @Test
    void shouldRetryNotificationWhenSmtpConnectionFails() throws Exception {
        // Arrange
        Notification notification = new Notification();
        notification.setSubject("Retry Integration Test - " + UUID.randomUUID());
        notification.setRecipient("integration-test@example.com");
        notification.setMessage("Testing retryable SMTP failure.");
        notification.setHtmlMessage("<p>Testing retryable SMTP failure.</p>");
        notification.setTenantId(1L);
        notification.setStatus(NotificationStatus.PENDING);
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setCreatedAt(Instant.now());

        notification = notificationRepository.saveAndFlush(notification);

        Long notificationId = notification.getId();

        // Act: publish notification ID to the main delivery queue
        rabbitTemplate.convertAndSend(
                "notification.exchange",
                "notification.delivery",
                notificationId.toString()
        );

        // Assert: first delivery attempt fails, and retry is scheduled
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    List<NotificationAttempt> attempts = notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(notificationId);

                    assertEquals(1, attempts.size());
                    assertEquals(AttemptStatus.FAILED, attempts.get(0).getStatus());

                    assertNotNull(attempts.get(0).getErrorMessage());
                });

        // Verify the message was routed to the 5-second retry queue
        await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> {
                    Integer retryQueueMessageCount = rabbitTemplate.execute(channel ->
                                    channel.queueDeclarePassive("notification.retry.5s.queue").getMessageCount());

                    assertNotNull(retryQueueMessageCount);
                    assertTrue(retryQueueMessageCount > 0);
                });
    }


    @Test
    void shouldMoveNotificationToDlqAfterMaximumAttempts() {
        // Arrange
        Notification notification = new Notification();
        notification.setSubject("DLQ Integration Test - " + UUID.randomUUID());
        notification.setRecipient("integration-test@example.com");
        notification.setMessage("Testing maximum delivery attempts.");
        notification.setHtmlMessage("<p>Testing maximum delivery attempts.</p>");
        notification.setTenantId(1L);
        notification.setStatus(NotificationStatus.PENDING);
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setCreatedAt(Instant.now());

        notification = notificationRepository.saveAndFlush(notification);

        Long notificationId = notification.getId();

        // Act
        rabbitTemplate.convertAndSend(
                "notification.exchange",
                "notification.delivery",
                notificationId.toString()
        );

        // Assert: wait for all three failed attempts and terminal status
        await()
                .atMost(Duration.ofSeconds(45))
                .untilAsserted(() -> {
                    Notification updatedNotification =
                            notificationRepository.findById(notificationId)
                                    .orElseThrow();

                    assertEquals(
                            NotificationStatus.FAILED,
                            updatedNotification.getStatus()
                    );

                    List<NotificationAttempt> attempts =
                            notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(
                                            notificationId
                                    );

                    assertEquals(3, attempts.size());

                    for (int i = 0; i < attempts.size(); i++) {
                        assertEquals(i + 1, attempts.get(i).getAttemptNumber());
                        assertEquals(
                                AttemptStatus.FAILED,
                                attempts.get(i).getStatus()
                        );
                    }

                    Integer dlqMessageCount = rabbitTemplate.execute(channel ->
                            channel.queueDeclarePassive(
                                    "notification.dlq"
                            ).getMessageCount()
                    );

                    assertNotNull(dlqMessageCount);
                    assertTrue(dlqMessageCount > 0);
                });
    }


    private static int findUnusedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    @TestConfiguration
    static class TestRabbitTopology {

        @Bean
        DirectExchange notificationExchange() {
            return new DirectExchange("notification.exchange", true, false);
        }

        @Bean
        Queue deliveryQueue() {
            return new Queue("notification.delivery.queue", true);
        }

        @Bean
        Binding deliveryBinding() {
            return BindingBuilder
                    .bind(deliveryQueue())
                    .to(notificationExchange())
                    .with("notification.delivery");
        }

        @Bean
        DirectExchange retryExchange() {
            return new DirectExchange("notification.retry.exchange", true, false);
        }

        @Bean
        Queue retry5sQueue() {
            return QueueBuilder
                    .durable("notification.retry.5s.queue")
                    .ttl(5000)
                    .deadLetterExchange("notification.exchange")
                    .deadLetterRoutingKey("notification.delivery")
                    .build();
        }

        @Bean
        Binding retry5sBinding() {
            return BindingBuilder
                    .bind(retry5sQueue())
                    .to(retryExchange())
                    .with("notification.retry.5s");
        }

        @Bean
        Queue retry10sQueue() {
            return QueueBuilder
                    .durable("notification.retry.10s.queue")
                    .ttl(10000)
                    .deadLetterExchange("notification.exchange")
                    .deadLetterRoutingKey("notification.delivery")
                    .build();
        }

        @Bean
        Binding retry10sBinding() {
            return BindingBuilder
                    .bind(retry10sQueue())
                    .to(retryExchange())
                    .with("notification.retry.10s");
        }

        @Bean
        DirectExchange dlqExchange() {
            return new DirectExchange("notification.dlq.exchange", true, false);
        }

        @Bean
        Queue dlqQueue() {
            return new Queue("notification.dlq", true);
        }

        @Bean
        Binding dlqBinding() {
            return BindingBuilder
                    .bind(dlqQueue())
                    .to(dlqExchange())
                    .with("notification.dlq");
        }
    }

}

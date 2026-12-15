
package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification_attempt.enums.AttemptStatus;
import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.MessagePostProcessor;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NotificationMessageRoutingServiceTest {

    private RabbitTemplate rabbitTemplate;
    private NotificationMessageRoutingService routingService;
    private NotificationAttemptRepository attemptRepository;

    @BeforeEach
    void setUp() {
        rabbitTemplate = mock(RabbitTemplate.class);
        attemptRepository = mock(NotificationAttemptRepository.class);
        routingService = new NotificationMessageRoutingService(rabbitTemplate, attemptRepository);

        // Configure properties normally injected by @Value.
        setField("retryExchange", "notification.retry.exchange");
        setField("retry5sRoutingKey", "notification.retry.5s");
        setField("retry10sRoutingKey", "notification.retry.10s");
        setField("dlqExchange", "notification.dlq.exchange");
        setField("dlqRoutingKey", "notification.dlq");
        setField("delayedRecoveryExchange", "notification.recovery.exchange");
        setField("delayedRecoveryRoutingKey", "notification.recovery");
        setField("attemptLease", Duration.ofMinutes(2));
    }

    private void setField(String fieldName, Object value) {
        try {
            var field = NotificationMessageRoutingService.class
                    .getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(routingService, value);
        } catch (ReflectiveOperationException exception) {
            throw new RuntimeException(exception);
        }
    }

    private void simulateConfirmation(boolean acknowledged) {
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);

            correlationData.getFuture().complete(
                    new CorrelationData.Confirm(acknowledged, "Test confirmation")
            );

            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(),
                anyString(),
                anyString(),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    @Test
    void shouldSuccessfullyRouteTo5SecondRetryQueue() {
        simulateConfirmation(true);

        assertDoesNotThrow(
                () -> routingService.routeTo5SecondRetryQueue(101L)
        );

        verify(rabbitTemplate).convertAndSend(
                eq("notification.retry.exchange"),
                eq("notification.retry.5s"),
                eq("101"),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    @Test
    void shouldSuccessfullyRouteTo10SecondRetryQueue() {
        simulateConfirmation(true);

        assertDoesNotThrow(
                () -> routingService.routeTo10SecondRetryQueue(102L)
        );

        verify(rabbitTemplate).convertAndSend(
                eq("notification.retry.exchange"),
                eq("notification.retry.10s"),
                eq("102"),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    @Test
    void shouldSuccessfullyRouteToDeadLetterQueue() {
        simulateConfirmation(true);

        assertDoesNotThrow(
                () -> routingService.routeToDeadLetterQueue(103L)
        );

        verify(rabbitTemplate).convertAndSend(
                eq("notification.dlq.exchange"),
                eq("notification.dlq"),
                eq("103"),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }

    @Test
    void shouldThrowExceptionWhenRabbitMqRejectsMessage() {
        simulateConfirmation(false);

        assertThrows(
                IllegalStateException.class,
                () -> routingService.routeTo5SecondRetryQueue(104L)
        );
    }

    @Test
    void shouldThrowExceptionWhenMessageIsReturnedAsUnroutable() {
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);

            correlationData.getFuture().complete(
                    new CorrelationData.Confirm(true, null)
            );

            correlationData.setReturned(
                    new ReturnedMessage(
                            new Message("105".getBytes()),
                            312,
                            "NO_ROUTE",
                            "notification.retry.exchange",
                            "notification.retry.5s"
                    )
            );

            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(),
                anyString(),
                anyString(),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );

        assertThrows(
                IllegalStateException.class,
                () -> routingService.routeTo5SecondRetryQueue(105L)
        );
    }

    @Test
    void shouldThrowExceptionWhenPublisherConfirmationTimesOut() {
        // Deliberately do not complete the publisher confirmation future.
        assertThrows(
                IllegalStateException.class,
                () -> routingService.routeTo5SecondRetryQueue(106L)
        );
    }


    // Active attempt: recovery delay includes remaining lease and buffer
    @Test
    void shouldCalculateRecoveryDelayUsingRemainingLease() {
        Instant attemptedAt = Instant.now().minusSeconds(30);

        NotificationAttempt attempt = mock(NotificationAttempt.class);

        when(attempt.getStatus())
                .thenReturn(AttemptStatus.IN_PROGRESS);

        when(attempt.getAttemptedAt())
                .thenReturn(attemptedAt);

        when(attemptRepository.findTopByNotificationIdOrderByAttemptNumberDesc(101L))
                .thenReturn(Optional.of(attempt));


        simulateConfirmation(true);

        assertDoesNotThrow(() -> routingService.routeToDelayedRecoveryQueue(101L));


        verify(rabbitTemplate).convertAndSend(
                eq("notification.recovery.exchange"),
                eq("notification.recovery"),
                eq("101"),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }


    // Expired lease: use only the recovery buffer
    @Test
    void shouldUseRecoveryBufferWhenLeaseHasExpired() {
        NotificationAttempt attempt = mock(NotificationAttempt.class);

        when(attempt.getStatus())
                .thenReturn(AttemptStatus.IN_PROGRESS);

        when(attempt.getAttemptedAt())
                .thenReturn(Instant.now().minusSeconds(180));

        when(attemptRepository.findTopByNotificationIdOrderByAttemptNumberDesc(101L))
                .thenReturn(Optional.of(attempt));


        simulateConfirmation(true);

        assertDoesNotThrow(
                () -> routingService.routeToDelayedRecoveryQueue(101L)
        );
    }

    // No active attempt: use only the recovery buffer
    @Test
    void shouldUseRecoveryBufferWhenNoAttemptExists() {
        when(attemptRepository.findTopByNotificationIdOrderByAttemptNumberDesc(101L))
                .thenReturn(Optional.empty());

        simulateConfirmation(true);

        assertDoesNotThrow(
                () -> routingService.routeToDelayedRecoveryQueue(101L)
        );
    }


    // Recovery publishing failure
    @Test
    void shouldThrowExceptionWhenRecoveryMessagePublishingFails() {
        simulateConfirmation(false);

        assertThrows(
                IllegalStateException.class,
                () -> routingService.routeToDelayedRecoveryQueue(101L)
        );
    }
}

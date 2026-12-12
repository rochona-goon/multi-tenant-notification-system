package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.enums.AttemptStartStatus;
import io.github.rochona.deliveryworker.notification.model.AttemptStartResult;
import io.github.rochona.deliveryworker.notification_attempt.enums.AttemptStatus;
import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationMessageRoutingService {

    private final RabbitTemplate rabbitTemplate;

    @Value("${notification.rabbitmq.retry-exchange}")
    private String retryExchange;

    @Value("${notification.rabbitmq.retry-5s-routing-key}")
    private String retry5sRoutingKey;

    @Value("${notification.rabbitmq.retry-10s-routing-key}")
    private String retry10sRoutingKey;

    @Value("${notification.rabbitmq.dlq-exchange}")
    private String dlqExchange;

    @Value("${notification.rabbitmq.dlq-routing-key}")
    private String dlqRoutingKey;

    @Value("${notification.rabbitmq.recovery-exchange}")
    private String delayedRecoveryExchange;

    @Value("${notification.rabbitmq.recovery-routing-key}")
    private String delayedRecoveryRoutingKey;

    @Value("${notification.delivery.attempt-lease}")
    private Duration attemptLease;

    private static final long CONFIRM_TIMEOUT_SECONDS = 5;
    private static final long RECOVERY_BUFFER_SECONDS = 3;

    private final NotificationAttemptRepository attemptRepository;

    public void routeTo5SecondRetryQueue(Long notificationId) {
        publish(retryExchange, retry5sRoutingKey, notificationId.toString(),
                "notification-" + notificationId + "-" + System.nanoTime(), 0L);
    }

    public void routeTo10SecondRetryQueue(Long notificationId) {
        publish(retryExchange, retry10sRoutingKey, notificationId.toString(),
                "notification-" + notificationId + "-" + System.nanoTime(), 0L);
    }

    public void routeToDeadLetterQueue(Long notificationId) {
        publish(dlqExchange, dlqRoutingKey, notificationId.toString(),
                "notification-" + notificationId + "-" + System.nanoTime(), 0L);
    }

    public void routeToDelayedRecoveryQueue(Long notificationId){

        int remainingLeaseSeconds = calculateRemainingLease(notificationId);

        long delayMillis = (remainingLeaseSeconds + RECOVERY_BUFFER_SECONDS) * 1000L;

//        if (delayMillis <= 0) {
//            throw new IllegalArgumentException("Recovery delay must be positive");
//        }

        publish(delayedRecoveryExchange, delayedRecoveryRoutingKey, notificationId.toString(),
                "notification-recovery-" + notificationId + "-" + System.nanoTime(), delayMillis);
    }


    public void routeRawMessageToDeadLetterQueue(String messageBody) {
        publish(
                dlqExchange,
                dlqRoutingKey,
                messageBody,
                "malformed-message-" + System.nanoTime(),
                0L
        );
    }

    private int calculateRemainingLease(Long notificationId) {

        Optional<NotificationAttempt> latestAttemptOptional =
                attemptRepository.findTopByNotificationIdOrderByAttemptNumberDesc(notificationId);

        if (latestAttemptOptional.isEmpty()) {
            return 0;
        }

        NotificationAttempt latestAttempt = latestAttemptOptional.get();

        if (latestAttempt.getStatus() != AttemptStatus.IN_PROGRESS) {
            return 0;
        }

        Instant leaseEnd = latestAttempt.getAttemptedAt().plus(attemptLease);

        long remainingSeconds = Math.max(0, (long) Math.ceil(
                        Duration.between(Instant.now(), leaseEnd).toMillis() / 1000.0));

        return (int) remainingSeconds;
    }

    private void publish(String exchange, String routingKey, String messageBody, String correlationId, long delayMillis) {

        CorrelationData correlationData = new CorrelationData(correlationId);

        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, messageBody,
                    (Message message) -> {
                        message.getMessageProperties()
                                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);


                        if (delayMillis > 0L) {
                            message.getMessageProperties()
                                    .setExpiration(String.valueOf(delayMillis));
                        }

                        return message;
                    },
                    correlationData
            );

            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            if (!confirm.ack()) {
                throw new IllegalStateException(
                        "RabbitMQ rejected the message: " + confirm.reason()
                );
            }

            if (correlationData.getReturned() != null) {
                throw new IllegalStateException(
                        "RabbitMQ returned an unroutable message"
                );
            }

            log.info(
                    "Message successfully routed to exchange {} with routing key {}",
                    exchange,
                    routingKey
            );

        } catch (TimeoutException exception) {
            throw new IllegalStateException(
                    "Timed out waiting for RabbitMQ publisher confirmation", exception
            );

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while waiting for RabbitMQ publisher confirmation", exception
            );

        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Failed to route message",
                    exception
            );
        }
    }

}

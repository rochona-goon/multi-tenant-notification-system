package io.github.rochona.deliveryworker.notification.messaging;

import com.rabbitmq.client.Channel;
import io.github.rochona.deliveryworker.notification.enums.DeliveryOutcomeStatus;
import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.exception.RetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.service.NotificationDeliveryService;
import io.github.rochona.deliveryworker.notification.service.NotificationDeliveryStateService;
import io.github.rochona.deliveryworker.notification.service.NotificationMessageRoutingService;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationMessageListener {

    private final NotificationDeliveryService notificationDeliveryService;
    private final NotificationAttemptRepository notificationAttemptRepository;
    private final NotificationMessageRoutingService messageRoutingService;
    private final NotificationDeliveryStateService deliveryStateService;

    @RabbitListener(
            queues = "${notification.rabbitmq.queue}",
            ackMode = "MANUAL",
            autoStartup = "${notification.rabbitmq.listener.enabled:false}"
    )
    public void consume(String notificationIdMessage, Message message, Channel channel) throws IOException {

        long deliveryTag = message.getMessageProperties().getDeliveryTag();

        Long notificationId;

        try {
            notificationId = Long.parseLong(notificationIdMessage);
        } catch (NumberFormatException exception) {
            log.error("Invalid notification ID message. Routing raw payload to DLQ: {}",
                    notificationIdMessage, exception);

            try {
                messageRoutingService.routeRawMessageToDeadLetterQueue(notificationIdMessage);

                // ACK only after the malformed payload is confirmed in the DLQ.
                channel.basicAck(deliveryTag, false);

            } catch (Exception routingException) {
                log.error("Failed to route malformed message to DLQ. Re-queuing original message.",
                        routingException);

                channel.basicNack(deliveryTag, false, true);
            }
            return;
        }

        try {
            DeliveryOutcomeStatus deliveryStatus = notificationDeliveryService.deliver(notificationId);

            if(deliveryStatus == DeliveryOutcomeStatus.ALREADY_PROCESSING){
                try {
                    // Route to delayedRecoveryQueue
                    messageRoutingService.routeToDelayedRecoveryQueue(notificationId);
                    log.info("Scheduled notification {} for delayed recovery", notificationId);
                } catch (Exception routingException) {
                    // Another worker owns this notification right now: never mark it FAILED here.
                    log.error("Failed to schedule delayed recovery for notification {}. Re-queuing original message.",
                            notificationId, routingException);

                    channel.basicNack(deliveryTag, false, true);
                    return;
                }
            }

            if(deliveryStatus == DeliveryOutcomeStatus.STALE_ATTEMPT){
                log.info(
                        "Ignoring stale delivery attempt for notification {}. " +
                                "Another worker has already taken ownership.",
                        notificationId
                );
            }

            if(deliveryStatus == DeliveryOutcomeStatus.NOT_FOUND){
                log.info("Notification {} does not exist", notificationId);
            }

            channel.basicAck(deliveryTag, false);

            log.info("Acknowledged message for notification: {}", notificationId);

        } catch (RetryableDeliveryException exception) {
            log.error("Retryable failure for notification: {}", notificationId, exception);

            handleRetryableFailure(notificationIdMessage, deliveryTag, channel);

        } catch (NonRetryableDeliveryException exception) {
            log.error("Non-retryable failure for notification: {}", notificationId, exception);

            handleDeadLetter(notificationIdMessage, deliveryTag, channel);

        } catch (Exception exception) {
            // Unexpected failures (database errors, bugs, lost lease, ...) must not be requeued
            // immediately: that would redeliver the same message in a tight loop with no limit.
            // Treat them like retryable failures instead: delayed retry queues, capped by the
            // attempt number, then the DLQ and FAILED status.
            log.error(
                    "Unexpected failure while processing notification: {}. Applying bounded retry policy.",
                    notificationIdMessage,
                    exception
            );

            handleRetryableFailure(notificationIdMessage, deliveryTag, channel);
        }

    }



    private void handleRetryableFailure(String notificationIdMessage, long deliveryTag, Channel channel) throws IOException {

        try {
            Long notificationId = Long.parseLong(notificationIdMessage);

            var latestAttempt = notificationAttemptRepository
                    .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId);

            boolean terminalFailure = false;

            if (latestAttempt.isEmpty()) {
                log.error(
                        "No delivery attempt found for notification {}. Routing to DLQ.", notificationId
                );

                messageRoutingService.routeToDeadLetterQueue(notificationId);
                terminalFailure = true;

            } else {
                int attemptNumber = latestAttempt.get().getAttemptNumber();

                switch (attemptNumber) {
                    case 1 -> messageRoutingService.routeTo5SecondRetryQueue(notificationId);

                    case 2 -> messageRoutingService.routeTo10SecondRetryQueue(notificationId);

                    default -> {
                        messageRoutingService.routeToDeadLetterQueue(notificationId);
                        terminalFailure = true;
                    }
                }
            }

            if (terminalFailure) {
                deliveryStateService.markNotificationAsFailed(notificationId);
            }

            // ACK only after routing and any required DB update succeed.
            channel.basicAck(deliveryTag, false);

        } catch (Exception exception) {

            log.error(
                    "Failed to route notification {}. Re-queuing original message.", notificationIdMessage, exception
            );

            channel.basicNack(deliveryTag, false, true);
        }
    }


    private void handleDeadLetter(String notificationIdMessage, long deliveryTag, Channel channel) throws IOException {

        try {
            Long notificationId = Long.parseLong(notificationIdMessage);

            messageRoutingService.routeToDeadLetterQueue(notificationId);

            // Mark notification FAILED only after successful DLQ routing.
            deliveryStateService.markNotificationAsFailed(notificationId);

            // ACK only after successful DLQ publishing.
            channel.basicAck(deliveryTag, false);

        } catch (Exception exception) {

            log.error(
                    "Failed to route notification {} to DLQ. Re-queuing original message.", notificationIdMessage, exception
            );

            channel.basicNack(deliveryTag, false, true);
        }
    }

}

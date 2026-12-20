package io.github.rochona.deliveryworker.notification.messaging;

import com.rabbitmq.client.Channel;
import io.github.rochona.deliveryworker.notification.enums.DeliveryOutcomeStatus;
import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.exception.RetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.service.NotificationDeliveryService;
import io.github.rochona.deliveryworker.notification.service.NotificationDeliveryStateService;
import io.github.rochona.deliveryworker.notification.service.NotificationMessageRoutingService;
import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationMessageListenerTest {

    @Mock
    private NotificationDeliveryService notificationDeliveryService;

    @Mock
    private NotificationAttemptRepository notificationAttemptRepository;

    @Mock
    private NotificationMessageRoutingService messageRoutingService;

    @Mock
    private NotificationDeliveryStateService deliveryStateService;


    @Mock
    private Channel channel;

    @InjectMocks
    private NotificationMessageListener notificationMessageListener;

    private Message message;

    private static final Long NOTIFICATION_ID = 101L;
    private static final long DELIVERY_TAG = 42L;



    @BeforeEach
    void setUp() {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(DELIVERY_TAG);

        message = new Message("101".getBytes(StandardCharsets.UTF_8), properties);
    }

    private NotificationAttempt createAttempt(int attemptNumber) {
        NotificationAttempt attempt = new NotificationAttempt();
        attempt.setNotificationId(NOTIFICATION_ID);
        attempt.setAttemptNumber(attemptNumber);
        return attempt;
    }

    @Test
    void shouldAcknowledgeMessageAfterSuccessfulProcessing() throws Exception {
        when(notificationDeliveryService.deliver(NOTIFICATION_ID))
                .thenReturn(DeliveryOutcomeStatus.DELIVERED);

        assertDoesNotThrow(() ->
                notificationMessageListener.consume(NOTIFICATION_ID.toString(), message, channel)
        );

        verify(notificationDeliveryService).deliver(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        verifyNoInteractions(notificationAttemptRepository, messageRoutingService);

    }


    @Test
    void shouldRouteUnexpectedFailureAfterFirstAttemptTo5SecondQueueInsteadOfRequeueingImmediately()
            throws Exception {

        doThrow(new RuntimeException("Database unavailable"))
                .when(notificationDeliveryService)
                .deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(1)));

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeTo5SecondRetryQueue(NOTIFICATION_ID);
        verify(messageRoutingService, never()).routeToDeadLetterQueue(anyLong());
        verify(deliveryStateService, never()).markNotificationAsFailed(anyLong());

        // The original message is acknowledged because a delayed copy now exists.
        verify(channel).basicAck(DELIVERY_TAG, false);

        // No immediate, unbounded requeue.
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void shouldRouteUnexpectedFailureAfterSecondAttemptTo10SecondQueue() throws Exception {

        doThrow(new IllegalStateException("Lease lost"))
                .when(notificationDeliveryService)
                .deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(2)));

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeTo10SecondRetryQueue(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void shouldDeadLetterAndMarkFailedWhenUnexpectedFailureOccursOnFinalAttempt() throws Exception {

        doThrow(new RuntimeException("Delivery failed"))
                .when(notificationDeliveryService)
                .deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(3)));

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeToDeadLetterQueue(NOTIFICATION_ID);
        verify(deliveryStateService).markNotificationAsFailed(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void shouldDeadLetterWhenUnexpectedFailureOccursBeforeAnyAttemptExists() throws Exception {

        doThrow(new RuntimeException("Unexpected bug"))
                .when(notificationDeliveryService)
                .deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.empty());

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeToDeadLetterQueue(NOTIFICATION_ID);
        verify(deliveryStateService).markNotificationAsFailed(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void shouldRequeueOriginalMessageOnlyWhenUnexpectedFailureAndRetryRoutingBothFail()
            throws Exception {

        doThrow(new RuntimeException("Delivery failed"))
                .when(notificationDeliveryService)
                .deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(1)));

        doThrow(new RuntimeException("RabbitMQ publish failed"))
                .when(messageRoutingService)
                .routeTo5SecondRetryQueue(NOTIFICATION_ID);

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(channel).basicNack(DELIVERY_TAG, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void shouldRouteFirstRetryableFailureTo5SecondQueue() throws Exception {

        doThrow(new RetryableDeliveryException(
                "Temporary SMTP failure",
                new RuntimeException()
        )).when(notificationDeliveryService).deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(1)));

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeTo5SecondRetryQueue(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        verify(deliveryStateService, never()).markNotificationAsFailed(anyLong());
    }

    @Test
    void shouldRouteSecondRetryableFailureTo10SecondQueue() throws Exception {

        doThrow(new RetryableDeliveryException(
                "Temporary SMTP failure",
                new RuntimeException()
        )).when(notificationDeliveryService).deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(2)));

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeTo10SecondRetryQueue(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        verify(deliveryStateService, never())
                .markNotificationAsFailed(anyLong());
    }

    @Test
    void shouldRouteThirdRetryableFailureDirectlyToDlq() throws Exception {

        doThrow(new RetryableDeliveryException(
                "Temporary SMTP failure",
                new RuntimeException()
        )).when(notificationDeliveryService).deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(3)));

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeToDeadLetterQueue(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(deliveryStateService).markNotificationAsFailed(NOTIFICATION_ID);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }


    @Test
    void shouldRouteUnsupportedNotificationChannelDirectlyToDlq() throws Exception {

        doThrow(new NonRetryableDeliveryException(
                "Unsupported notification channel: SMS"
        )).when(notificationDeliveryService).deliver(NOTIFICATION_ID);

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        // The unsupported channel should be routed to the DLQ.
        verify(messageRoutingService)
                .routeToDeadLetterQueue(NOTIFICATION_ID);

        // No delivery attempt should be queried or processed.
        verifyNoInteractions(notificationAttemptRepository);

        // The notification should be marked as failed.
        verify(deliveryStateService)
                .markNotificationAsFailed(NOTIFICATION_ID);

        // ACK only after successful DLQ routing and status update.
        verify(channel).basicAck(DELIVERY_TAG, false);

        // No requeue should happen for a non-retryable failure.
        verify(channel, never())
                .basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void shouldRequeueOriginalMessageWhenRetryRoutingFails() throws Exception {

        doThrow(new RetryableDeliveryException(
                "Temporary SMTP failure",
                new RuntimeException()
        )).when(notificationDeliveryService).deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.of(createAttempt(1)));

        doThrow(new RuntimeException("RabbitMQ publish failed"))
                .when(messageRoutingService)
                .routeTo5SecondRetryQueue(NOTIFICATION_ID);

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeTo5SecondRetryQueue(NOTIFICATION_ID);
        verify(channel).basicNack(DELIVERY_TAG, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }


    @Test
    void shouldNotMarkNotificationFailedWhenDlqRoutingFails() throws Exception {

        doThrow(new NonRetryableDeliveryException("Invalid recipient"))
                .when(notificationDeliveryService)
                .deliver(NOTIFICATION_ID);

        doThrow(new RuntimeException("RabbitMQ publish failed"))
                .when(messageRoutingService)
                .routeToDeadLetterQueue(NOTIFICATION_ID);

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeToDeadLetterQueue(NOTIFICATION_ID);

        verify(deliveryStateService, never())
                .markNotificationAsFailed(anyLong());

        verify(channel).basicNack(DELIVERY_TAG, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }


    @Test
    void shouldRequeueOriginalMessageWhenMarkingNotificationFailedThrows() throws Exception {

        doThrow(new NonRetryableDeliveryException("Invalid recipient"))
                .when(notificationDeliveryService)
                .deliver(NOTIFICATION_ID);

        doThrow(new RuntimeException("Database update failed"))
                .when(deliveryStateService)
                .markNotificationAsFailed(NOTIFICATION_ID);

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService).routeToDeadLetterQueue(NOTIFICATION_ID);

        verify(deliveryStateService)
                .markNotificationAsFailed(NOTIFICATION_ID);

        verify(channel).basicNack(DELIVERY_TAG, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }




    // 1. Invalid notification ID is routed to DLQ and ACKed

    @Test
    void shouldRouteInvalidNotificationIdToDlqAndAckMessage() throws Exception {
        String invalidMessageBody = "abc";

        Message message = new Message(
                invalidMessageBody.getBytes(StandardCharsets.UTF_8),
                new MessageProperties()
        );

        message.getMessageProperties().setDeliveryTag(DELIVERY_TAG);

        notificationMessageListener.consume(
                invalidMessageBody,
                message,
                channel
        );
        verify(messageRoutingService)
                .routeRawMessageToDeadLetterQueue(invalidMessageBody);

        verify(channel).basicAck(DELIVERY_TAG, false);

        verify(notificationDeliveryService, never())
                .deliver(anyLong());
    }


    // 2. Empty notification ID is routed to DLQ

    @Test
    void shouldRouteEmptyNotificationIdToDlqAndAckMessage() throws Exception {
        String emptyMessageBody = "";

        Message message = new Message(
                emptyMessageBody.getBytes(StandardCharsets.UTF_8),
                new MessageProperties()
        );

        message.getMessageProperties().setDeliveryTag(DELIVERY_TAG);

        notificationMessageListener.consume(
                emptyMessageBody,
                message,
                channel
        );

        verify(messageRoutingService)
                .routeRawMessageToDeadLetterQueue(emptyMessageBody);

        verify(channel).basicAck(DELIVERY_TAG, false);

        verify(notificationDeliveryService, never())
                .deliver(anyLong());
    }


    // 3. ACK original message only after DLQ routing succeeds

    @Test
    void shouldAckOriginalMessageAfterSuccessfulDlqRouting() throws Exception {
        String invalidMessageBody = "not-a-number";

        Message message = new Message(
                invalidMessageBody.getBytes(StandardCharsets.UTF_8),
                new MessageProperties()
        );

        message.getMessageProperties().setDeliveryTag(DELIVERY_TAG);

        notificationMessageListener.consume(
                invalidMessageBody,
                message,
                channel
        );

        InOrder inOrder = inOrder(messageRoutingService, channel);

        inOrder.verify(messageRoutingService)
                .routeRawMessageToDeadLetterQueue(invalidMessageBody);

        inOrder.verify(channel)
                .basicAck(DELIVERY_TAG, false);
    }


    // 4. NACK and requeue if DLQ routing fails

    @Test
    void shouldNackAndRequeueMessageWhenDlqRoutingFails() throws Exception {
        String invalidMessageBody = "abc";

        Message message = new Message(
                invalidMessageBody.getBytes(StandardCharsets.UTF_8),
                new MessageProperties()
        );

        message.getMessageProperties().setDeliveryTag(DELIVERY_TAG);

        doThrow(new RuntimeException("DLQ publish failed"))
                .when(messageRoutingService)
                .routeRawMessageToDeadLetterQueue(invalidMessageBody);

        notificationMessageListener.consume(
                invalidMessageBody,
                message,
                channel
        );

        verify(messageRoutingService)
                .routeRawMessageToDeadLetterQueue(invalidMessageBody);

        verify(channel)
                .basicNack(DELIVERY_TAG, false, true);

        verify(channel, never())
                .basicAck(DELIVERY_TAG, false);

        verify(notificationDeliveryService, never())
                .deliver(anyLong());
    }



    @Test
    void shouldRouteToDlqAndMarkFailedWhenNoDeliveryAttemptExists()
            throws Exception {

        doThrow(new RetryableDeliveryException(
                "Temporary SMTP failure",
                new RuntimeException()
        )).when(notificationDeliveryService).deliver(NOTIFICATION_ID);

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(NOTIFICATION_ID))
                .thenReturn(Optional.empty());

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(messageRoutingService)
                .routeToDeadLetterQueue(NOTIFICATION_ID);

        verify(deliveryStateService)
                .markNotificationAsFailed(NOTIFICATION_ID);

        verify(channel).basicAck(DELIVERY_TAG, false);

        verify(channel, never())
                .basicNack(anyLong(), anyBoolean(), anyBoolean());
    }




    // Test: ALREADY_PROCESSING publishes recovery and ACKs original
    @Test
    void shouldRouteAlreadyProcessingNotificationToRecoveryQueueAndAckOriginalMessage()
            throws Exception {

        // Arrange
        when(notificationDeliveryService.deliver(NOTIFICATION_ID))
                .thenReturn(DeliveryOutcomeStatus.ALREADY_PROCESSING);

        // Act
        notificationMessageListener.consume(NOTIFICATION_ID.toString(), message, channel);


        // Verify
        InOrder inOrder = inOrder(notificationDeliveryService, messageRoutingService, channel);

        inOrder.verify(notificationDeliveryService).deliver(NOTIFICATION_ID);

        inOrder.verify(messageRoutingService).routeToDelayedRecoveryQueue(NOTIFICATION_ID);

        inOrder.verify(channel).basicAck(DELIVERY_TAG, false);


        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());

        verify(messageRoutingService, never()).routeTo5SecondRetryQueue(anyLong());
        verify(messageRoutingService, never()).routeTo10SecondRetryQueue(anyLong());
        verify(messageRoutingService, never()).routeToDeadLetterQueue(anyLong());
    }


    // Test: Recovery publishing fails
    @Test
    void shouldNackAndRequeueOriginalMessageWhenRecoveryRoutingFails()
            throws Exception {

        when(notificationDeliveryService.deliver(NOTIFICATION_ID))
                .thenReturn(DeliveryOutcomeStatus.ALREADY_PROCESSING);

        doThrow(new RuntimeException("Recovery publishing failed"))
                .when(messageRoutingService)
                .routeToDelayedRecoveryQueue(NOTIFICATION_ID);

        notificationMessageListener.consume(NOTIFICATION_ID.toString(), message, channel);

        verify(messageRoutingService).routeToDelayedRecoveryQueue(NOTIFICATION_ID);
        verify(channel).basicNack(DELIVERY_TAG, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(messageRoutingService, never()).routeToDeadLetterQueue(anyLong());
        verify(deliveryStateService, never()).markNotificationAsFailed(anyLong());
    }


    // Test: ALREADY_COMPLETED does not schedule recovery

    @Test
    void shouldAckAlreadyCompletedNotificationWithoutSchedulingRecovery()
            throws Exception {

        when(notificationDeliveryService.deliver(NOTIFICATION_ID))
                .thenReturn(DeliveryOutcomeStatus.ALREADY_COMPLETED);

        notificationMessageListener.consume(NOTIFICATION_ID.toString(), message, channel);

        verify(notificationDeliveryService).deliver(NOTIFICATION_ID);
        verify(messageRoutingService, never()).routeToDelayedRecoveryQueue(anyLong());
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }



    // stale-attempt ACK test
    @Test
    void shouldAcknowledgeStaleAttemptWithoutRetryingOrDeadLettering()
            throws Exception {

        when(notificationDeliveryService.deliver(NOTIFICATION_ID))
                .thenReturn(DeliveryOutcomeStatus.STALE_ATTEMPT);

        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(),
                message,
                channel
        );

        verify(notificationDeliveryService).deliver(NOTIFICATION_ID);

        // ACK the original message.
        verify(channel).basicAck(DELIVERY_TAG, false);

        // No retry, recovery, or DLQ routing should happen.
        verifyNoInteractions(notificationAttemptRepository, messageRoutingService);

        // Do not mark the notification as FAILED.
        verify(deliveryStateService, never())
                .markNotificationAsFailed(anyLong());

        verify(channel, never())
                .basicNack(anyLong(), anyBoolean(), anyBoolean());
    }


    @Test
    void shouldAcknowledgeMessageWhenNotificationDoesNotExist() throws Exception {
        // Arrange
        when(notificationDeliveryService.deliver(NOTIFICATION_ID))
                .thenReturn(DeliveryOutcomeStatus.NOT_FOUND);

        // Act
        notificationMessageListener.consume(
                NOTIFICATION_ID.toString(), message, channel
        );

        // Assert
        verify(notificationDeliveryService).deliver(NOTIFICATION_ID);
        verify(channel).basicAck(DELIVERY_TAG, false);

        verify(channel, never())
                .basicNack(anyLong(), anyBoolean(), anyBoolean());

        verifyNoInteractions(notificationAttemptRepository, messageRoutingService);

        verify(deliveryStateService, never())
                .markNotificationAsFailed(anyLong());
    }


}

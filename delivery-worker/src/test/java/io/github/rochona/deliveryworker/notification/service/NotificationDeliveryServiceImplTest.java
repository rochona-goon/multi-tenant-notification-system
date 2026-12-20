package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.enums.AttemptStartStatus;
import io.github.rochona.deliveryworker.notification.enums.DeliveryOutcomeStatus;
import io.github.rochona.deliveryworker.notification.enums.NotificationChannel;
import io.github.rochona.deliveryworker.notification.enums.NotificationStatus;
import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.model.AttemptStartResult;
import io.github.rochona.deliveryworker.notification.model.Notification;
import io.github.rochona.deliveryworker.notification.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationDeliveryServiceImplTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationDeliveryStateService stateService;

    @Mock
    private EmailSender emailSender;

    @Mock
    private SmtpExceptionClassifier smtpExceptionClassifier;

    @InjectMocks
    private NotificationDeliveryServiceImpl deliveryService;

    @Test
    void shouldSendEmailSuccessfully() throws Exception {

        Long notificationId = 1L;
        Long attemptId = 10L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setSubject("Test Subject");
        notification.setMessage("Test message");
        notification.setHtmlMessage("<h1>Test message</h1>");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.PENDING);


        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        when(stateService.startAttempt(notificationId))
                .thenReturn(new AttemptStartResult(
                        AttemptStartStatus.STARTED, attemptId));

        deliveryService.deliver(notificationId);

        verify(stateService).startAttempt(notificationId);

        verify(emailSender).sendEmail(
                "test@example.com",
                "Test Subject",
                "Test message",
                "<h1>Test message</h1>");

        verify(stateService).markAsSuccessful(notificationId, attemptId);
        verify(stateService, never()).markAsFailed(anyLong(), anyString());
    }


    @Test
    void shouldMarkAttemptAsFailedWhenEmailSendingFails() throws Exception {

        Long notificationId = 1L;
        Long attemptId = 10L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setSubject("Test Subject");
        notification.setMessage("Test message");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.PENDING);

        RuntimeException smtpException = new RuntimeException("SMTP server unavailable");

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        when(stateService.startAttempt(notificationId))
                .thenReturn(new AttemptStartResult(AttemptStartStatus.STARTED, attemptId));


        doThrow(smtpException)
                .when(emailSender).sendEmail(
                        "test@example.com",
                        "Test Subject",
                        "Test message",
                        null);

        when(stateService.markAsFailed(attemptId, "SMTP server unavailable"))
                .thenReturn(true);

        when(smtpExceptionClassifier.classify(eq(notificationId), any(Exception.class)))
                .thenReturn(new NonRetryableDeliveryException("Email sending failed"));


        NonRetryableDeliveryException exception = assertThrows(
                NonRetryableDeliveryException.class,
                () -> deliveryService.deliver(notificationId)
        );

        assertTrue(exception.getMessage().contains("Email sending failed"));


        // Verify the calls

        verify(stateService).markAsFailed(attemptId, "SMTP server unavailable");

        verify(smtpExceptionClassifier).classify(notificationId, smtpException);

        verify(stateService, never()).markAsSuccessful(anyLong(), anyLong());
    }


    @Test
    void shouldSkipSuppressedNotification() {

        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.SUPPRESSED);

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        deliveryService.deliver(notificationId);

        verify(notificationRepository).findById(notificationId);

        verify(stateService, never()).startAttempt(anyLong());

        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    void shouldSkipAlreadySentNotification() {

        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.SENT);

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        deliveryService.deliver(notificationId);

        verify(stateService, never()).startAttempt(anyLong());
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(), anyString());

    }


    @Test
    void shouldSkipAlreadyDeliveredNotification() {

        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.SENT);

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        deliveryService.deliver(notificationId);

        verify(stateService, never()).startAttempt(anyLong());
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    void shouldRejectUnsupportedNotificationChannel() {

        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setChannel(NotificationChannel.SMS);
        notification.setStatus(NotificationStatus.PENDING);

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        NonRetryableDeliveryException exception = assertThrows(
                NonRetryableDeliveryException.class,
                () -> deliveryService.deliver(notificationId)
        );

        assertTrue(exception.getMessage().contains("Unsupported notification channel"));

        verify(stateService, never()).startAttempt(anyLong());
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(), anyString());

    }


    @Test
    void shouldReturnNotFoundWhenNotificationDoesNotExist() {
        // Arrange
        Long notificationId = 999999999L;

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.empty());

        // Act
        DeliveryOutcomeStatus result = deliveryService.deliver(notificationId);

        // Assert
        assertEquals(DeliveryOutcomeStatus.NOT_FOUND, result);

        verify(notificationRepository).findById(notificationId);
        verifyNoInteractions(emailSender, stateService, smtpExceptionClassifier);
    }



    @ParameterizedTest
    @EnumSource(
            value = AttemptStartStatus.class,
            names = {"ALREADY_PROCESSING", "ALREADY_COMPLETED"}
    )
    void shouldNotSendEmailWhenAttemptCannotBeStarted(AttemptStartStatus status) {

        // Arrange

        Long notificationId = 101L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.PENDING);

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        when(stateService.startAttempt(notificationId))
                .thenReturn(new AttemptStartResult(status, null));

        // Act
        deliveryService.deliver(notificationId);

        // Assert
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(), nullable(String.class));
        verify(stateService, never()).markAsSuccessful(anyLong(), anyLong());
    }

    @Test
    void shouldReturnNotFoundWhenNotificationIsDeletedBeforeAttemptStarts() {
        // Arrange

        Long notificationId = 101L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.PENDING);

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        when(stateService.startAttempt(notificationId))
                .thenReturn(new AttemptStartResult(AttemptStartStatus.NOT_FOUND, null));

        // Act
        DeliveryOutcomeStatus result = deliveryService.deliver(notificationId);

        // Assert
        assertEquals(DeliveryOutcomeStatus.NOT_FOUND, result);

        verifyNoInteractions(emailSender);
        verify(stateService, never()).markAsSuccessful(anyLong(), anyLong());
        verify(stateService, never()).markAsFailed(anyLong(), anyString());
    }

    @Test
    void shouldThrowNonRetryableExceptionWhenRetriesAreExhausted() {
        // Arrange

        Long notificationId = 101L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.PENDING);
        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        when(stateService.startAttempt(notificationId))
                .thenReturn(new AttemptStartResult(
                        AttemptStartStatus.RETRIES_EXHAUSTED,
                        null
                ));

        // Act & Assert
        assertThrows(
                NonRetryableDeliveryException.class,
                () -> deliveryService.deliver(notificationId)
        );

        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(), anyString());
    }



    // stale-attempt test
    @Test
    void shouldReturnStaleAttemptWhenWorkerNoLongerOwnsAttempt() throws Exception {

        Long notificationId = 1L;
        Long attemptId = 10L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setRecipient("test@example.com");
        notification.setSubject("Test Subject");
        notification.setMessage("Test message");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.PENDING);

        RuntimeException smtpException =
                new RuntimeException("SMTP server unavailable");

        when(notificationRepository.findById(notificationId))
                .thenReturn(Optional.of(notification));

        when(stateService.startAttempt(notificationId))
                .thenReturn(new AttemptStartResult(
                        AttemptStartStatus.STARTED, attemptId));

        doThrow(smtpException)
                .when(emailSender).sendEmail(
                        "test@example.com",
                        "Test Subject",
                        "Test message",
                        null);

        when(stateService.markAsFailed(attemptId, "SMTP server unavailable"))
                .thenReturn(false);

        DeliveryOutcomeStatus result = deliveryService.deliver(notificationId);

        assertEquals(DeliveryOutcomeStatus.STALE_ATTEMPT, result);

        verify(stateService).markAsFailed(
                attemptId, "SMTP server unavailable");

        verify(smtpExceptionClassifier, never())
                .classify(eq(notificationId), any(Exception.class));

        verify(stateService, never())
                .markAsSuccessful(anyLong(), anyLong());
    }



}

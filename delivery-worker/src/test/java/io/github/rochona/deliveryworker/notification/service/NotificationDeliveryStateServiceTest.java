package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.enums.AttemptStartStatus;
import io.github.rochona.deliveryworker.notification.model.AttemptStartResult;
import io.github.rochona.deliveryworker.notification.model.Notification;
import io.github.rochona.deliveryworker.notification.repository.NotificationRepository;
import io.github.rochona.deliveryworker.notification.enums.NotificationStatus;
import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import io.github.rochona.deliveryworker.notification_attempt.enums.AttemptStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationDeliveryStateServiceTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationAttemptRepository notificationAttemptRepository;

    @InjectMocks
    private NotificationDeliveryStateService stateService;


    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(stateService, "attemptLease", Duration.ofMinutes(2));
        ReflectionTestUtils.setField(stateService, "maxAttempts", 3);
    }


    @Test
    void shouldStartFirstAttemptWhenNoPreviousAttemptExists() {
        Long notificationId = 1L;
        Long attemptId = 100L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId))
                .thenReturn(Optional.empty());

        when(notificationAttemptRepository.save(any(NotificationAttempt.class)))
                .thenAnswer(invocation -> {
                    NotificationAttempt attempt = invocation.getArgument(0);
                    attempt.setId(attemptId);
                    return attempt;
                });

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.STARTED, result.status());
        assertEquals(attemptId, result.attemptId());

        ArgumentCaptor<NotificationAttempt> captor =
                ArgumentCaptor.forClass(NotificationAttempt.class);

        verify(notificationAttemptRepository).save(captor.capture());

        NotificationAttempt savedAttempt = captor.getValue();

        assertEquals(notificationId, savedAttempt.getNotificationId());
        assertEquals(1, savedAttempt.getAttemptNumber());
        assertEquals(AttemptStatus.IN_PROGRESS, savedAttempt.getStatus());
    }


    @Test
    void shouldReturnAlreadyProcessingWhenLatestAttemptIsWithinLease() {
        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        NotificationAttempt existingAttempt = new NotificationAttempt();
        existingAttempt.setId(100L);
        existingAttempt.setNotificationId(notificationId);
        existingAttempt.setAttemptNumber(1);
        existingAttempt.setStatus(AttemptStatus.IN_PROGRESS);
        existingAttempt.setAttemptedAt(Instant.now().minusSeconds(30));

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId))
                .thenReturn(Optional.of(existingAttempt));

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.ALREADY_PROCESSING, result.status());
        assertNull(result.attemptId());

        verify(notificationAttemptRepository, never()).save(any(NotificationAttempt.class));
    }


    @Test
    void shouldMarkStaleAttemptAsFailedAndStartNextAttempt() {
        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        NotificationAttempt staleAttempt = new NotificationAttempt();
        staleAttempt.setId(100L);
        staleAttempt.setNotificationId(notificationId);
        staleAttempt.setAttemptNumber(1);
        staleAttempt.setStatus(AttemptStatus.IN_PROGRESS);
        staleAttempt.setAttemptedAt(Instant.now().minus(Duration.ofMinutes(3)));

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId))
                .thenReturn(Optional.of(staleAttempt));

        when(notificationAttemptRepository.save(any(NotificationAttempt.class)))
                .thenAnswer(invocation -> {
                    NotificationAttempt attempt = invocation.getArgument(0);
                    attempt.setId(101L);
                    return attempt;
                });

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.STARTED, result.status());
        assertEquals(101L, result.attemptId());

        assertEquals(AttemptStatus.FAILED, staleAttempt.getStatus());
        assertNotNull(staleAttempt.getCompletedAt());
        assertEquals(
                "Attempt lease expired before delivery completed.",
                staleAttempt.getErrorMessage()
        );

        ArgumentCaptor<NotificationAttempt> captor =
                ArgumentCaptor.forClass(NotificationAttempt.class);

        verify(notificationAttemptRepository).save(captor.capture());

        NotificationAttempt newAttempt = captor.getValue();

        assertEquals(2, newAttempt.getAttemptNumber());
        assertEquals(AttemptStatus.IN_PROGRESS, newAttempt.getStatus());
    }


    @Test
    void shouldReturnRetriesExhaustedWhenMaximumAttemptsAreReached() {
        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        NotificationAttempt staleAttempt = new NotificationAttempt();
        staleAttempt.setId(102L);
        staleAttempt.setNotificationId(notificationId);
        staleAttempt.setAttemptNumber(3);
        staleAttempt.setStatus(AttemptStatus.IN_PROGRESS);
        staleAttempt.setAttemptedAt(Instant.now().minus(Duration.ofMinutes(3)));

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationAttemptRepository
                .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId))
                .thenReturn(Optional.of(staleAttempt));

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.RETRIES_EXHAUSTED, result.status());
        assertNull(result.attemptId());

        assertEquals(AttemptStatus.FAILED, staleAttempt.getStatus());

        verify(notificationAttemptRepository, never()).save(any(NotificationAttempt.class));
    }


    @Test
    void shouldReturnNotFoundWhenNotificationIsDeletedBeforeAttemptStarts() {
        Long notificationId = 1L;

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.empty());

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.NOT_FOUND, result.status());
        assertNull(result.attemptId());

        verifyNoInteractions(notificationAttemptRepository);
    }


    @Test
    void shouldReturnAlreadyCompletedWhenNotificationIsSent() {
        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.SENT);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.ALREADY_COMPLETED, result.status());
        assertNull(result.attemptId());

        verify(notificationAttemptRepository, never())
                .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId);

        verify(notificationAttemptRepository, never())
                .save(any(NotificationAttempt.class));
    }


    @Test
    void shouldReturnAlreadyCompletedWhenNotificationIsSuppressed() {
        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.SUPPRESSED);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.ALREADY_COMPLETED, result.status());
        assertNull(result.attemptId());

        verify(notificationAttemptRepository, never())
                .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId);

        verify(notificationAttemptRepository, never())
                .save(any(NotificationAttempt.class));
    }


    @Test
    void shouldReturnAlreadyCompletedWhenNotificationIsDelivered() {
        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.SENT);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.ALREADY_COMPLETED, result.status());
        assertNull(result.attemptId());

        verify(notificationAttemptRepository, never())
                .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId);

        verify(notificationAttemptRepository, never())
                .save(any(NotificationAttempt.class));
    }


    @Test
    void shouldMarkNotificationAsFailed() {
        Long notificationId = 1L;

        stateService.markNotificationAsFailed(notificationId);

        verify(notificationRepository)
                .markAsFailedIfPending(notificationId);

        verify(notificationRepository, never())
                .findById(notificationId);
    }

    @Test
    void shouldReturnAlreadyCompletedWhenNotificationIsFailed() {
        Long notificationId = 1L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.FAILED);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        AttemptStartResult result = stateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.ALREADY_COMPLETED, result.status());

        verify(notificationRepository).findByIdWithLock(notificationId);
        verifyNoInteractions(notificationAttemptRepository);
    }




    @Test
    void shouldMarkAttemptAndNotificationAsSuccessful() {
        Long notificationId = 1L;
        Long attemptId = 100L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationRepository.markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class)))
                .thenReturn(1);

        when(notificationAttemptRepository.markSuccessfulIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class)))
                .thenReturn(1);

        stateService.markAsSuccessful(notificationId, attemptId);

        verify(notificationRepository).findByIdWithLock(notificationId);

        verify(notificationRepository).markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class));

        verify(notificationAttemptRepository).markSuccessfulIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class));
    }


    @Test
    void shouldMarkAttemptAsFailed() {
        Long attemptId = 100L;
        Long notificationId = 1L;

        NotificationAttempt attempt = new NotificationAttempt();
        attempt.setId(attemptId);
        attempt.setNotificationId(notificationId);
        attempt.setStatus(AttemptStatus.IN_PROGRESS);

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        String errorMessage = "SMTP connection failed";

        when(notificationAttemptRepository.findById(attemptId))
                .thenReturn(Optional.of(attempt));

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationAttemptRepository.markFailedIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class),
                eq(errorMessage)))
                .thenReturn(1);

        assertTrue(stateService.markAsFailed(attemptId, errorMessage));

        verify(notificationAttemptRepository).findById(attemptId);

        verify(notificationRepository).findByIdWithLock(notificationId);

        verify(notificationAttemptRepository).markFailedIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class),
                eq(errorMessage));
    }


    @Test
    void shouldRejectSuccessfulTransitionWhenAttemptBelongsToAnotherNotification() {
        Long notificationId = 1L;
        Long attemptId = 100L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        // Conditional update fails because this attempt does not belong
        // to the supplied notification.
        when(notificationRepository.markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class)))
                .thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> stateService.markAsSuccessful(notificationId, attemptId)
        );

        verify(notificationRepository).findByIdWithLock(notificationId);

        verify(notificationRepository).markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class));

        verify(notificationAttemptRepository, never())
                .markSuccessfulIfAttemptOwned(
                        anyLong(),
                        anyLong(),
                        any(Instant.class),
                        any(Instant.class));
    }

    @Test
    void shouldRejectMarkingSuccessfulAttemptAsSuccessfulAgain() {
        Long notificationId = 1L;
        Long attemptId = 100L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.SENT);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationRepository.markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class)))
                .thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> stateService.markAsSuccessful(notificationId, attemptId)
        );

        verify(notificationRepository).markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class));

        verify(notificationAttemptRepository, never())
                .markSuccessfulIfAttemptOwned(
                        anyLong(),
                        anyLong(),
                        any(Instant.class),
                        any(Instant.class));
    }


    @Test
    void shouldRejectMarkingFailedAttemptAsSuccessful() {
        Long notificationId = 1L;
        Long attemptId = 100L;

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationRepository.markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class)))
                .thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> stateService.markAsSuccessful(notificationId, attemptId)
        );

        verify(notificationRepository).markAsSentIfAttemptOwned(
                eq(notificationId),
                eq(attemptId),
                any(Instant.class));

        verify(notificationAttemptRepository, never())
                .markSuccessfulIfAttemptOwned(
                        anyLong(),
                        anyLong(),
                        any(Instant.class),
                        any(Instant.class));
    }


    @Test
    void shouldNotMarkSuccessfulAttemptAsFailedAgain() {
        Long attemptId = 100L;
        Long notificationId = 1L;

        NotificationAttempt attempt = new NotificationAttempt();
        attempt.setId(attemptId);
        attempt.setNotificationId(notificationId);
        attempt.setStatus(AttemptStatus.SUCCESS);

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.SENT);

        String errorMessage = "Late failure";

        when(notificationAttemptRepository.findById(attemptId))
                .thenReturn(Optional.of(attempt));

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationAttemptRepository.markFailedIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class),
                eq(errorMessage)))
                .thenReturn(0);

        assertFalse(stateService.markAsFailed(attemptId, errorMessage));

        verify(notificationAttemptRepository).markFailedIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class),
                eq(errorMessage));
    }

    @Test
    void shouldNotMarkFailedAttemptAsFailedAgain() {
        Long attemptId = 100L;
        Long notificationId = 1L;

        NotificationAttempt attempt = new NotificationAttempt();
        attempt.setId(attemptId);
        attempt.setNotificationId(notificationId);
        attempt.setStatus(AttemptStatus.FAILED);

        Notification notification = new Notification();
        notification.setId(notificationId);
        notification.setStatus(NotificationStatus.PENDING);

        String errorMessage = "Another failure";

        when(notificationAttemptRepository.findById(attemptId))
                .thenReturn(Optional.of(attempt));

        when(notificationRepository.findByIdWithLock(notificationId))
                .thenReturn(Optional.of(notification));

        when(notificationAttemptRepository.markFailedIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class),
                eq(errorMessage)))
                .thenReturn(0);

        assertFalse(stateService.markAsFailed(attemptId, errorMessage));

        verify(notificationAttemptRepository).markFailedIfAttemptOwned(
                eq(attemptId),
                eq(notificationId),
                any(Instant.class),
                any(Instant.class),
                eq(errorMessage));
    }
}
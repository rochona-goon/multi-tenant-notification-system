package io.github.rochona.deliveryworker.notification.service;


import io.github.rochona.deliveryworker.notification.enums.AttemptStartStatus;
import io.github.rochona.deliveryworker.notification.model.AttemptStartResult;
import io.github.rochona.deliveryworker.notification.model.Notification;
import io.github.rochona.deliveryworker.notification.repository.NotificationRepository;
import io.github.rochona.deliveryworker.notification.enums.NotificationStatus;
import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import io.github.rochona.deliveryworker.notification_attempt.enums.AttemptStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class NotificationDeliveryStateService {

    private final NotificationRepository notificationRepository;
    private final NotificationAttemptRepository notificationAttemptRepository;

    @Value("${notification.delivery.attempt-lease:PT2M}")
    private Duration attemptLease;

    @Value("${notification.delivery.max-attempts:3}")
    private int maxAttempts;


    @Transactional
    public AttemptStartResult startAttempt(Long notificationId) {

        Optional<Notification> notificationOptional =
                notificationRepository.findByIdWithLock(notificationId);

        // The notification may be deleted between the worker's initial lookup and this lock.
        // That is an expected outcome, not an error worth retrying.
        if (notificationOptional.isEmpty()) {
            return new AttemptStartResult(AttemptStartStatus.NOT_FOUND, null);
        }

        Notification notification = notificationOptional.get();

        if (notification.getStatus() == NotificationStatus.SUPPRESSED
                || notification.getStatus() == NotificationStatus.SENT
                || notification.getStatus() == NotificationStatus.FAILED) {

            return new AttemptStartResult(AttemptStartStatus.ALREADY_COMPLETED, null);
        }

        // Fetch latest attempt for that notification

        Optional<NotificationAttempt> latestAttemptOptional = notificationAttemptRepository
                        .findTopByNotificationIdOrderByAttemptNumberDesc(notificationId);

        if (latestAttemptOptional.isPresent()) {
            NotificationAttempt latestAttempt = latestAttemptOptional.get();
            AttemptStatus latestStatus = latestAttempt.getStatus();

            if (latestStatus == AttemptStatus.SUCCESS) {
                return new AttemptStartResult(AttemptStartStatus.ALREADY_COMPLETED, null);
            }

            if (latestStatus == AttemptStatus.IN_PROGRESS) {

                Instant leaseExpiry = latestAttempt.getAttemptedAt().plus(attemptLease);

                if (Instant.now().isBefore(leaseExpiry)) {
                    return new AttemptStartResult(AttemptStartStatus.ALREADY_PROCESSING, null);
                }

                // The previous worker did not finish within the lease.
                latestAttempt.setStatus(AttemptStatus.FAILED);
                latestAttempt.setErrorMessage("Attempt lease expired before delivery completed.");
                latestAttempt.setCompletedAt(Instant.now());
            }
        }

        // calculate the next attempt number
        int nextAttemptNumber = latestAttemptOptional
                .map(attempt -> attempt.getAttemptNumber() + 1)
                .orElse(1);


        if (nextAttemptNumber > maxAttempts) {
            return new AttemptStartResult(AttemptStartStatus.RETRIES_EXHAUSTED, null);
        }


        // Create entry for new attempt
        NotificationAttempt newAttempt = new NotificationAttempt();
        newAttempt.setNotificationId(notificationId);
        newAttempt.setAttemptNumber(nextAttemptNumber);
        newAttempt.setStatus(AttemptStatus.IN_PROGRESS); // Sets the status to IN_PROGRESS

        // Save in DB and return the attempt ID
        NotificationAttempt savedAttempt = notificationAttemptRepository.save(newAttempt);

        return new AttemptStartResult(
                AttemptStartStatus.STARTED, savedAttempt.getId()
        );
    }


    @Transactional
    public void markAsSuccessful(Long notificationId, Long attemptId) {

        // 1. Lock notification first, consistent with startAttempt().
        notificationRepository.findByIdWithLock(notificationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Notification not found: " + notificationId
                ));

        Instant now = Instant.now();
        Instant leaseCutoff = now.minus(attemptLease);

        // 1. Update notification only if this attempt still owns it.
        int notificationUpdated = notificationRepository.markAsSentIfAttemptOwned(
                                    notificationId, attemptId, leaseCutoff);

        if (notificationUpdated == 0) {
            throw new IllegalStateException("Cannot mark notification as sent because attempt " + attemptId +
                    " no longer owns notification " + notificationId);
        }

        // 2. Mark the attempt successful only if it is still active.
        int attemptUpdated = notificationAttemptRepository.markSuccessfulIfAttemptOwned(
                        attemptId,
                        notificationId,
                        leaseCutoff,
                        now
                );

        if (attemptUpdated == 0) {
            throw new IllegalStateException("Cannot mark attempt as successful because attempt "
                            + attemptId + " is no longer owned");
        }
    }



    @Transactional
    public boolean markAsFailed(Long attemptId, String errorMessage) {

        // Get the notification ID associated with this attempt.
        NotificationAttempt initialAttempt =
                notificationAttemptRepository.findById(attemptId)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Notification attempt not found: " + attemptId
                        ));

        Long notificationId = initialAttempt.getNotificationId();

        // Lock notification first, consistent with startAttempt().
        notificationRepository.findByIdWithLock(notificationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Notification not found: " + notificationId
                ));

        Instant now = Instant.now();
        Instant leaseCutoff = now.minus(attemptLease);

        // Mark failed only if this worker still owns the attempt.
        int attemptUpdated =
                notificationAttemptRepository.markFailedIfAttemptOwned(
                        attemptId,
                        notificationId,
                        leaseCutoff,
                        now,
                        errorMessage
                );

        if (attemptUpdated == 0) {
            // The attempt is no longer owned by this worker.
            // Do not overwrite a newer attempt's state.
            return false;
        }
        return true;
    }



    @Transactional
    public void markNotificationAsFailed(Long notificationId) {
        notificationRepository.markAsFailedIfPending(notificationId);
    }
}

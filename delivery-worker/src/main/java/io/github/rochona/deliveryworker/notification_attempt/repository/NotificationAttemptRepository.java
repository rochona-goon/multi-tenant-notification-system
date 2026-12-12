package io.github.rochona.deliveryworker.notification_attempt.repository;

import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationAttemptRepository
        extends JpaRepository<NotificationAttempt, Long> {

    List<NotificationAttempt> findByNotificationIdOrderByAttemptNumberAsc(Long notificationId);

    Optional<NotificationAttempt> findTopByNotificationIdOrderByAttemptNumberDesc(Long notificationId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
    UPDATE notification_attempts
    SET status = 'SUCCESS',
        completed_at = :now
    WHERE id = :attemptId
      AND notification_id = :notificationId
      AND status = 'IN_PROGRESS'
      AND attempted_at > :leaseCutoff
    """, nativeQuery = true)
    int markSuccessfulIfAttemptOwned(
            @Param("attemptId") Long attemptId,
            @Param("notificationId") Long notificationId,
            @Param("leaseCutoff") Instant leaseCutoff,
            @Param("now") Instant now
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
    UPDATE notification_attempts
    SET status = 'FAILED',
        error_message = :errorMessage,
        completed_at = :now
    WHERE id = :attemptId
      AND notification_id = :notificationId
      AND status = 'IN_PROGRESS'
      AND attempted_at > :leaseCutoff
    """, nativeQuery = true)
    int markFailedIfAttemptOwned(
            @Param("attemptId") Long attemptId,
            @Param("notificationId") Long notificationId,
            @Param("leaseCutoff") Instant leaseCutoff,
            @Param("now") Instant now,
            @Param("errorMessage") String errorMessage
    );
}


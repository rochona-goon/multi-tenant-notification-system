package io.github.rochona.deliveryworker.notification.repository;

import io.github.rochona.deliveryworker.notification.model.Notification;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT n FROM Notification n WHERE n.id = :notificationId")
    Optional<Notification> findByIdWithLock(@Param("notificationId") Long notificationId);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
    UPDATE notifications n
    SET status = 'SENT',
        version = version + 1
    WHERE n.id = :notificationId
      AND n.status = 'PENDING'
      AND EXISTS (
          SELECT 1
          FROM notification_attempts a
          WHERE a.id = :attemptId
            AND a.notification_id = n.id
            AND a.status = 'IN_PROGRESS'
            AND a.attempted_at > :leaseCutoff
            AND a.attempt_number = (
                SELECT MAX(latest.attempt_number)
                FROM notification_attempts latest
                WHERE latest.notification_id = n.id
            )
      )
    """, nativeQuery = true)
    int markAsSentIfAttemptOwned(@Param("notificationId") Long notificationId,
                                 @Param("attemptId") Long attemptId, @Param("leaseCutoff") Instant leaseCutoff);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
    UPDATE notifications
    SET status = 'FAILED',
        version = version + 1
    WHERE id = :notificationId
      AND status = 'PENDING'
    """, nativeQuery = true)
    int markAsFailedIfPending(@Param("notificationId") Long notificationId);


}


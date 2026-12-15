package io.github.rochona.notificationsystem.outbox.repository;

import io.github.rochona.notificationsystem.outbox.model.OutboxEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    @Query(value = """
            SELECT * FROM outbox_events
            WHERE
                (
                    status = 'PENDING'
                    AND next_attempt_at <= :now
                )
                OR
                (
                    status = 'PROCESSING'
                    AND locked_until <= :now
                )
            ORDER BY created_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> findEventsToClaim(@Param("now") Instant now, @Param("batchSize") int batchSize);



    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE outbox_events
        SET status = 'PUBLISHED',
            published_at = :now,
            locked_until = NULL,
            last_error = NULL,
            version = version + 1
        WHERE id = :eventId
          AND status = 'PROCESSING'
          AND locked_until = :claimedUntil
          AND publish_attempt_count = :claimAttemptCount
          AND locked_until > :now
        """, nativeQuery = true)
    int markAsPublishedIfClaimOwned(@Param("eventId") Long eventId, @Param("claimedUntil") Instant claimedUntil,
            @Param("claimAttemptCount") int claimAttemptCount, @Param("now") Instant now);



    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE outbox_events
        SET status = 'PENDING',
            next_attempt_at = :nextAttemptAt,
            locked_until = NULL,
            last_error = :errorMessage,
            version = version + 1
        WHERE id = :eventId
          AND status = 'PROCESSING'
          AND locked_until = :claimedUntil
          AND publish_attempt_count = :claimAttemptCount
          AND locked_until > :now
        """, nativeQuery = true)
    int scheduleRetryIfClaimOwned(@Param("eventId") Long eventId, @Param("claimedUntil") Instant claimedUntil,
            @Param("claimAttemptCount") int claimAttemptCount, @Param("now") Instant now,
            @Param("nextAttemptAt") Instant nextAttemptAt, @Param("errorMessage") String errorMessage);


    long deleteByNotification_Id(Long notificationId);

    boolean existsByNotification_Id(Long notificationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT e
    FROM OutboxEvent e
    WHERE e.notification.id = :notificationId
    """)
    Optional<OutboxEvent> findByNotificationIdWithLock(
            @Param("notificationId") Long notificationId
    );


}

package io.github.rochona.notificationsystem.notification.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class NotificationAttemptQueryRepository {

    private final JdbcTemplate jdbcTemplate;

    public boolean existsByNotificationId(Long notificationId) {
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM notification_attempts
                    WHERE notification_id = ?
                )
                """,
                Boolean.class,
                notificationId
        );

        return Boolean.TRUE.equals(exists);
    }
}
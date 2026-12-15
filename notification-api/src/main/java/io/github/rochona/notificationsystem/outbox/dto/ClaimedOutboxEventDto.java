package io.github.rochona.notificationsystem.outbox.dto;

import java.time.Instant;

public record ClaimedOutboxEventDto(Long eventId,
                                    Long notificationId,
                                    Instant lockedUntil,
                                    int publishAttemptCount) {
}

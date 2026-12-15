package io.github.rochona.notificationsystem.outbox.service;

import io.github.rochona.notificationsystem.outbox.enums.OutboxEventStatus;
import io.github.rochona.notificationsystem.outbox.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class OutboxEventStatusService {

    private final OutboxEventRepository outboxEventRepository;

    @Transactional
    public boolean markAsPublished(Long eventId, Instant claimedUntil, int claimAttemptCount) {

        int updated = outboxEventRepository.markAsPublishedIfClaimOwned(
                eventId, claimedUntil, claimAttemptCount, Instant.now());

        return updated == 1;
    }

    @Transactional
    public boolean scheduleRetry(Long eventId, Instant claimedUntil, int claimAttemptCount, String errorMessage) {

        var optionalEvent = outboxEventRepository.findById(eventId);

        if (optionalEvent.isEmpty()) {
            return false;
        }

        var event = optionalEvent.get();

        // Exponential backoff: 5, 10, 20, 40... seconds, capped at 15 minutes.
        long exponent = Math.min(Math.max(event.getPublishAttemptCount() - 1, 0), 8);
        long delaySeconds = Math.min(5L * (1L << exponent), 900L);

        Instant now = Instant.now();
        Instant nextAttemptAt = now.plusSeconds(delaySeconds);

        int updated = outboxEventRepository.scheduleRetryIfClaimOwned(
                eventId, claimedUntil, claimAttemptCount, now, nextAttemptAt, errorMessage);

        return updated == 1;
    }
}

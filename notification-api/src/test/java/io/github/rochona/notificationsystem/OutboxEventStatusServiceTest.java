package io.github.rochona.notificationsystem;

import io.github.rochona.notificationsystem.outbox.model.OutboxEvent;
import io.github.rochona.notificationsystem.outbox.repository.OutboxEventRepository;
import io.github.rochona.notificationsystem.outbox.enums.OutboxEventStatus;
import io.github.rochona.notificationsystem.outbox.service.OutboxEventStatusService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
        import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxEventStatusServiceTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @InjectMocks
    private OutboxEventStatusService outboxEventStatusService;


    @Test
    void shouldMarkEventAsPublishedWhenClaimIsValid() {
        // Arrange
        Instant claimedUntil = Instant.now().plusSeconds(60);
        int claimAttemptCount = 2;

        when(outboxEventRepository.markAsPublishedIfClaimOwned(
                eq(1L),
                eq(claimedUntil),
                eq(claimAttemptCount),
                any(Instant.class)
        )).thenReturn(1);

        // Act
        boolean result = outboxEventStatusService.markAsPublished(
                1L,
                claimedUntil,
                claimAttemptCount
        );

        // Assert
        assertTrue(result);

        verify(outboxEventRepository).markAsPublishedIfClaimOwned(
                eq(1L),
                eq(claimedUntil),
                eq(claimAttemptCount),
                any(Instant.class)
        );

        verifyNoMoreInteractions(outboxEventRepository);
    }

    @Test
    void shouldReturnFalseWhenPublishingClaimIsNoLongerValid() {
        // Arrange
        Instant claimedUntil = Instant.now().plusSeconds(60);

        when(outboxEventRepository.markAsPublishedIfClaimOwned(
                eq(1L),
                eq(claimedUntil),
                eq(2),
                any(Instant.class)
        )).thenReturn(0);

        // Act
        boolean result = outboxEventStatusService.markAsPublished(
                1L,
                claimedUntil,
                2
        );

        // Assert
        assertFalse(result);
    }


    @Test
    void shouldScheduleRetryWithExponentialBackoff() {
        // Arrange
        Instant claimedUntil = Instant.now().plusSeconds(60);

        OutboxEvent event = new OutboxEvent();
        event.setStatus(OutboxEventStatus.PROCESSING);
        event.setPublishAttemptCount(2);
        event.setLockedUntil(claimedUntil);

        when(outboxEventRepository.findById(1L))
                .thenReturn(Optional.of(event));

        when(outboxEventRepository.scheduleRetryIfClaimOwned(
                eq(1L),
                eq(claimedUntil),
                eq(2),
                any(Instant.class),
                any(Instant.class),
                eq("Broker rejected message")
        )).thenReturn(1);

        // Act
        boolean result = outboxEventStatusService.scheduleRetry(
                1L,
                claimedUntil,
                2,
                "Broker rejected message"
        );

        // Assert
        assertTrue(result);

        ArgumentCaptor<Instant> nowCaptor = ArgumentCaptor.forClass(Instant.class);

        ArgumentCaptor<Instant> nextAttemptCaptor = ArgumentCaptor.forClass(Instant.class);

        verify(outboxEventRepository).scheduleRetryIfClaimOwned(
                eq(1L),
                eq(claimedUntil),
                eq(2),
                nowCaptor.capture(),
                nextAttemptCaptor.capture(),
                eq("Broker rejected message")
        );

        Instant now = nowCaptor.getValue();
        Instant nextAttemptAt = nextAttemptCaptor.getValue();

        // Attempt 2 produces a 10-second retry delay.
        assertEquals(Duration.ofSeconds(10), Duration.between(now, nextAttemptAt));

        verify(outboxEventRepository).findById(1L);
    }

    @Test
    void shouldReturnFalseWhenRetryClaimIsNoLongerValid() {
        // Arrange
        Instant claimedUntil = Instant.now().plusSeconds(60);

        OutboxEvent event = new OutboxEvent();
        event.setPublishAttemptCount(2);

        when(outboxEventRepository.findById(1L))
                .thenReturn(Optional.of(event));

        when(outboxEventRepository.scheduleRetryIfClaimOwned(
                eq(1L),
                eq(claimedUntil),
                eq(2),
                any(Instant.class),
                any(Instant.class),
                eq("Broker rejected message")
        )).thenReturn(0);

        // Act
        boolean result = outboxEventStatusService.scheduleRetry(
                1L,
                claimedUntil,
                2,
                "Broker rejected message"
        );

        // Assert
        assertFalse(result);
    }

    @Test
    void shouldReturnFalseWhenEventDoesNotExist() {
        // Arrange
        when(outboxEventRepository.findById(1L))
                .thenReturn(Optional.empty());

        // Act
        boolean result = outboxEventStatusService.scheduleRetry(
                1L,
                Instant.now().plusSeconds(60),
                2,
                "Broker rejected message"
        );

        // Assert
        assertFalse(result);

        verify(outboxEventRepository).findById(1L);
        verifyNoMoreInteractions(outboxEventRepository);
    }

}

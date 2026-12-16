package io.github.rochona.notificationsystem;

import io.github.rochona.notificationsystem.notification.model.Notification;
import io.github.rochona.notificationsystem.outbox.dto.ClaimedOutboxEventDto;
import io.github.rochona.notificationsystem.outbox.service.OutboxEventClaimService;
import io.github.rochona.notificationsystem.outbox.enums.OutboxEventStatus;
import io.github.rochona.notificationsystem.outbox.model.OutboxEvent;
import io.github.rochona.notificationsystem.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
        import static org.mockito.ArgumentMatchers.*;
        import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxEventClaimServiceTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @InjectMocks
    private OutboxEventClaimService outboxEventClaimService;

    @BeforeEach
    void setUp() {
        // Use reflection because these fields are injected using @Value.
        org.springframework.test.util.ReflectionTestUtils.setField(
                outboxEventClaimService, "batchSize", 10
        );

        ReflectionTestUtils.setField(
                outboxEventClaimService, "lockDurationSeconds", 120L
        );
    }


    @Test
    void shouldClaimEligibleEvents() {

        // Arrange
        Notification notification = new Notification();
        notification.setId(101L);

        OutboxEvent event = new OutboxEvent();
        event.setId(1L);
        event.setNotification(notification);
        event.setStatus(OutboxEventStatus.PENDING);
        event.setPublishAttemptCount(0);

        when(outboxEventRepository.findEventsToClaim(
                any(Instant.class), eq(10)
        )).thenReturn(List.of(event));

        // Act
        List<ClaimedOutboxEventDto> result =
                outboxEventClaimService.claimEvents();

        // Assert
        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).eventId());
        assertEquals(101L, result.get(0).notificationId());

        assertEquals(OutboxEventStatus.PROCESSING, event.getStatus());
        assertEquals(1, event.getPublishAttemptCount());

        ArgumentCaptor<Instant> nowCaptor =
                ArgumentCaptor.forClass(Instant.class);

        verify(outboxEventRepository).findEventsToClaim(
                nowCaptor.capture(), eq(10)
        );

        Instant expectedLockedUntil =
                nowCaptor.getValue().plusSeconds(120)
                        .truncatedTo(ChronoUnit.MICROS);

        assertEquals(expectedLockedUntil, event.getLockedUntil());

    }


    @Test
    void shouldReturnEmptyListWhenNoEventsAreEligible() {

        // Arrange
        when(outboxEventRepository.findEventsToClaim(
                any(Instant.class), eq(10)
        )).thenReturn(List.of());

        // Act
        List<ClaimedOutboxEventDto> result = outboxEventClaimService.claimEvents();

        // Assert
        assertTrue(result.isEmpty());

        verify(outboxEventRepository).findEventsToClaim(
                any(Instant.class), eq(10)
        );
    }
}

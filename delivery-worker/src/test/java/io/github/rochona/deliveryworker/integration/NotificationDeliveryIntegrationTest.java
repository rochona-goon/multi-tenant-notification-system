package io.github.rochona.deliveryworker.integration;

import io.github.rochona.deliveryworker.notification.enums.AttemptStartStatus;
import io.github.rochona.deliveryworker.notification.enums.NotificationChannel;
import io.github.rochona.deliveryworker.notification.enums.NotificationStatus;
import io.github.rochona.deliveryworker.notification.model.AttemptStartResult;
import io.github.rochona.deliveryworker.notification.model.Notification;
import io.github.rochona.deliveryworker.notification.repository.NotificationRepository;
import io.github.rochona.deliveryworker.notification.service.EmailSender;
import io.github.rochona.deliveryworker.notification.service.NotificationDeliveryStateService;
import io.github.rochona.deliveryworker.notification_attempt.enums.AttemptStatus;
import io.github.rochona.deliveryworker.notification_attempt.model.NotificationAttempt;
import io.github.rochona.deliveryworker.notification_attempt.repository.NotificationAttemptRepository;
import org.junit.jupiter.api.Test;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.QueueBuilder;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.JsonNode;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(
        properties = {
                "notification.rabbitmq.listener.enabled=true",
                "spring.rabbitmq.listener.simple.concurrency=2",
                "spring.rabbitmq.listener.simple.max-concurrency=2",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.mail.host=localhost",
                "spring.mail.port=1025",
                "spring.mail.properties.mail.smtp.auth=false",
                "spring.mail.properties.mail.smtp.starttls.enable=false",
                "notification.delivery.attempt-lease=PT10S"
        }
)
@Testcontainers
@Import(NotificationDeliveryIntegrationTest.TestRabbitTopology.class)
public class NotificationDeliveryIntegrationTest {

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Container
    static final RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4-management");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry){
        // PostgreSQL Testcontainer
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);

        // RabbitMQ Testcontainer
        registry.add("spring.rabbitmq.host", rabbit::getHost);
        registry.add("spring.rabbitmq.port", rabbit::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbit::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbit::getAdminPassword);
    }

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private NotificationAttemptRepository notificationAttemptRepository;

    @Autowired
    private RestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private EmailSender emailSender;

    @MockitoSpyBean
    private NotificationDeliveryStateService deliveryStateService;

    @Value("${notification.rabbitmq.queue}")
    private String deliveryQueue;



    @Test
    void shouldDeliverEmailAndUpdateNotificationStatus() throws Exception {
        // Arrange
        Notification notification = createPendingEmailNotification();

        String uniqueSubject = notification.getSubject();

        rabbitTemplate.convertAndSend(
                "",
                deliveryQueue,
                notification.getId().toString()
        );

        // Act & Assert
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    Notification updatedNotification = notificationRepository
                            .findById(notification.getId()).orElseThrow();

                    assertEquals(NotificationStatus.SENT, updatedNotification.getStatus());

                    List<NotificationAttempt> attempts = notificationAttemptRepository
                            .findByNotificationIdOrderByAttemptNumberAsc(notification.getId());

                    assertEquals(1, attempts.size());
                    assertEquals(AttemptStatus.SUCCESS, attempts.get(0).getStatus());
                });

        // Verify email arrived in Mailpit
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    JsonNode response = restTemplate.getForObject(
                            "http://localhost:8025/api/v1/search?query="
                                    + URLEncoder.encode(uniqueSubject, StandardCharsets.UTF_8),
                            JsonNode.class
                    );

                    assertNotNull(response);
                    assertTrue(response.toString().contains(uniqueSubject));
                    assertTrue(response.toString().contains("integration-test@example.com"));
                });
    }

    @Test
    void shouldNotSendDuplicateEmailWhenSameNotificationIdIsReceivedAgain() {
        // Arrange
        Notification notification = createPendingEmailNotification();
        Long notificationId = notification.getId();
        String uniqueSubject = notification.getSubject();

        // Act 1: publish the first message
        rabbitTemplate.convertAndSend(
                "",
                deliveryQueue,
                notificationId.toString()
        );

        // Wait for the first delivery to complete
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    Notification updatedNotification = notificationRepository
                            .findById(notificationId).orElseThrow();

                    assertEquals(NotificationStatus.SENT, updatedNotification.getStatus());

                    List<NotificationAttempt> attempts = notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(notificationId);

                    assertEquals(1, attempts.size());
                    assertEquals(AttemptStatus.SUCCESS, attempts.get(0).getStatus());
                });


        // Act 2: publish the same notification ID again
        rabbitTemplate.convertAndSend(
                "",
                deliveryQueue,
                notificationId.toString()
        );

        // Assert: duplicate message must not create another attempt
        await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    List<NotificationAttempt> attempts = notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(notificationId);

                    assertEquals(1, attempts.size());

                    assertEquals(AttemptStatus.SUCCESS, attempts.get(0).getStatus());
                });


        // Verify exactly one matching email exists in Mailpit
        await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    JsonNode response = restTemplate.getForObject(
                            "http://localhost:8025/api/v1/search?query=" +
                                    URLEncoder.encode(uniqueSubject, StandardCharsets.UTF_8), JsonNode.class
                    );

                    assertNotNull(response);
                    assertTrue(response.toString().contains(uniqueSubject));

                    JsonNode messages = response.path("messages");
                    assertEquals(1, messages.size());
                });
    }


    @Test
    void shouldSkipSuppressedNotificationWithoutSendingEmail() {
        // Arrange
        Notification notification = createPendingEmailNotification();
        notification.setStatus(NotificationStatus.SUPPRESSED);
        notification = notificationRepository.saveAndFlush(notification);

        Long notificationId = notification.getId();
        String uniqueSubject = notification.getSubject();

        // Act
        rabbitTemplate.convertAndSend(
                "",
                deliveryQueue,
                notificationId.toString()
        );

        // Assert: notification remains suppressed
        await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    Notification updatedNotification = notificationRepository
                            .findById(notificationId).orElseThrow();

                    assertEquals(NotificationStatus.SUPPRESSED, updatedNotification.getStatus());

                    List<NotificationAttempt> attempts = notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(notificationId);

                    assertTrue(attempts.isEmpty());
                });

        // Verify no email was sent
        await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> {
                    JsonNode response = restTemplate.getForObject(
                            "http://localhost:8025/api/v1/search?query="
                                    + URLEncoder.encode(uniqueSubject, StandardCharsets.UTF_8), JsonNode.class);

                    assertNotNull(response);
                    JsonNode messages = response.path("messages");

                    assertEquals(0, messages.size());
                });
    }


    @Test
    void shouldAcknowledgeMessageWhenNotificationDoesNotExist() {
        // Arrange: use an ID that does not exist in the test database
        Long missingNotificationId = 999999999L;

        // Act: publish the nonexistent notification ID
        rabbitTemplate.convertAndSend(
                "",
                deliveryQueue,
                missingNotificationId.toString()
        );

        // Assert: message should be consumed and acknowledged
        await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    Integer queueMessageCount = rabbitTemplate.execute(
                            channel -> channel.queueDeclarePassive(
                                    deliveryQueue
                            ).getMessageCount()
                    );

                    assertNotNull(queueMessageCount);
                    assertEquals(0, queueMessageCount);
                });
    }



    @Test
    void shouldRecoverExpiredInProgressAttemptAndDeliverNotification() {

        // Arrange: create a pending notification
        Notification notification = createPendingEmailNotification();
        Long notificationId = notification.getId();
        String uniqueSubject = notification.getSubject();

        // Simulate an attempt left IN_PROGRESS when the Worker stopped
        NotificationAttempt staleAttempt = new NotificationAttempt();
        staleAttempt.setNotificationId(notificationId);
        staleAttempt.setAttemptNumber(1);
        staleAttempt.setStatus(AttemptStatus.IN_PROGRESS);

        notificationAttemptRepository.saveAndFlush(staleAttempt);

        // Directly backdate the timestamp in the test database.
        // JPA's @PrePersist and updatable=false do not affect this JDBC update.
        jdbcTemplate.update(
                "UPDATE notification_attempts SET attempted_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(3))),
                staleAttempt.getId()
        );

        // Act: simulate the notification being redelivered after recovery
        rabbitTemplate.convertAndSend(
                "",
                deliveryQueue,
                notificationId.toString()
        );

        // Assert: stale attempt is recovered and a new attempt succeeds
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    Notification updatedNotification = notificationRepository.findById(notificationId).orElseThrow();

                    assertEquals(NotificationStatus.SENT, updatedNotification.getStatus());

                    List<NotificationAttempt> attempts = notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(notificationId);

                    assertEquals(2, attempts.size());

                    // The expired attempt should be marked failed
                    assertEquals(1, attempts.get(0).getAttemptNumber());
                    assertEquals(AttemptStatus.FAILED, attempts.get(0).getStatus());

                    // A new attempt should successfully deliver the notification
                    assertEquals(2, attempts.get(1).getAttemptNumber());
                    assertEquals(AttemptStatus.SUCCESS, attempts.get(1).getStatus());
                });


        // Verify the email was delivered to Mailpit
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    JsonNode response = restTemplate.getForObject(
                            "http://localhost:8025/api/v1/search?query="
                                    + URLEncoder.encode(uniqueSubject, StandardCharsets.UTF_8), JsonNode.class);

                    assertNotNull(response);

                    JsonNode messages = response.path("messages");
                    assertEquals(1, messages.size());
                    assertTrue(response.toString().contains(uniqueSubject));
                    assertTrue(response.toString().contains("integration-test@example.com"));
                });
    }



    @Test
    void shouldNotSendDuplicateEmailWhenSameNotificationIsProcessedConcurrently()
            throws Exception {

        // Arrange
        Notification notification = createPendingEmailNotification();

        Long notificationId = notification.getId();
        String uniqueSubject = notification.getSubject();

        CountDownLatch emailSendStarted = new CountDownLatch(1);
        CountDownLatch allowEmailToFinish = new CountDownLatch(1);

        // Both deliveries must reach the real startAttempt() method.
        CountDownLatch bothAttemptsStarted = new CountDownLatch(2);

        doAnswer(invocation -> {
            bothAttemptsStarted.countDown();

            Object result = invocation.callRealMethod();
            return result;
        }).when(deliveryStateService).startAttempt(notificationId);

        doAnswer(invocation -> {
            emailSendStarted.countDown();

            if (!allowEmailToFinish.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "Timed out waiting to release the test email send");
            }

            // Continue with the real SMTP send to Mailpit.
            return invocation.callRealMethod();

        }).when(emailSender).sendEmail(
                anyString(),
                anyString(),
                anyString(),
                anyString()
        );

        try {
            // Act 1: publish the first delivery.
            rabbitTemplate.convertAndSend(
                    "",
                    deliveryQueue,
                    notificationId.toString()
            );

            // Wait until the first worker reaches the email sender.
            assertTrue(
                    emailSendStarted.await(10, TimeUnit.SECONDS),
                    "First delivery did not reach the email sender"
            );

            // Act 2: publish the duplicate while the first send is paused.
            rabbitTemplate.convertAndSend(
                    "",
                    deliveryQueue,
                    notificationId.toString()
            );

            // Wait until both deliveries have called startAttempt().
            assertTrue(
                    bothAttemptsStarted.await(10, TimeUnit.SECONDS),
                    "Both deliveries did not reach startAttempt()"
            );

        } finally {
            // Always release the first worker, even if an assertion fails.
            allowEmailToFinish.countDown();
        }

        // Assert: notification was delivered successfully.
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    Notification updatedNotification =
                            notificationRepository.findById(notificationId)
                                    .orElseThrow();

                    assertEquals(
                            NotificationStatus.SENT,
                            updatedNotification.getStatus()
                    );

                    List<NotificationAttempt> attempts =
                            notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(
                                            notificationId
                                    );

                    assertEquals(1, attempts.size());
                    assertEquals(
                            AttemptStatus.SUCCESS,
                            attempts.get(0).getStatus()
                    );
                });

        // Assert: exactly one matching email arrived in Mailpit.
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    JsonNode response = restTemplate.getForObject(
                            "http://localhost:8025/api/v1/search?query="
                                    + URLEncoder.encode(
                                    uniqueSubject,
                                    StandardCharsets.UTF_8
                            ),
                            JsonNode.class
                    );

                    assertNotNull(response);

                    JsonNode messages = response.path("messages");
                    assertEquals(1, messages.size());
                });
    }



    @Test
    void shouldNotAllowStaleWorkerToOverwriteNewerAttempt() {

        // Arrange: create a pending notification
        Notification notification = createPendingEmailNotification();
        Long notificationId = notification.getId();

        // Create attempt 1, which represents the stale worker.
        NotificationAttempt staleAttempt = new NotificationAttempt();
        staleAttempt.setNotificationId(notificationId);
        staleAttempt.setAttemptNumber(1);
        staleAttempt.setStatus(AttemptStatus.IN_PROGRESS);

        notificationAttemptRepository.saveAndFlush(staleAttempt);

        // Expire attempt 1's lease (configured as 2 minutes).
        jdbcTemplate.update(
                "UPDATE notification_attempts SET attempted_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(3))),
                staleAttempt.getId()
        );

        // Act 1: recovery starts attempt 2 and marks attempt 1 as FAILED.
        AttemptStartResult result =
                deliveryStateService.startAttempt(notificationId);

        assertEquals(AttemptStartStatus.STARTED, result.status());
        assertNotNull(result.attemptId());

        Long newerAttemptId = result.attemptId();

        // Act 2: stale worker 1 finishes late and tries to mark itself FAILED.
        deliveryStateService.markAsFailed(
                staleAttempt.getId(),
                "Late failure from stale worker"
        );

        // Assert: attempt 1 remains FAILED with the lease-expiration reason.
        NotificationAttempt persistedStaleAttempt =
                notificationAttemptRepository.findById(staleAttempt.getId())
                        .orElseThrow();

        assertEquals(AttemptStatus.FAILED, persistedStaleAttempt.getStatus());
        assertEquals(
                "Attempt lease expired before delivery completed.",
                persistedStaleAttempt.getErrorMessage()
        );

        // Assert: attempt 2 remains IN_PROGRESS.
        NotificationAttempt newerAttempt =
                notificationAttemptRepository.findById(newerAttemptId)
                        .orElseThrow();

        assertEquals(2, newerAttempt.getAttemptNumber());
        assertEquals(AttemptStatus.IN_PROGRESS, newerAttempt.getStatus());

        // Notification itself must not be changed by the stale failure.
        Notification persistedNotification =
                notificationRepository.findById(notificationId)
                        .orElseThrow();

        assertEquals(NotificationStatus.PENDING, persistedNotification.getStatus());
    }




    @Test
    void shouldRecoverAndDeliverNotificationAfterDelayedRecoveryMessageReturns() {

        // Arrange: create a pending notification
        Notification notification = createPendingEmailNotification();

        Long notificationId = notification.getId();
        String uniqueSubject = notification.getSubject();

        // Simulate an existing worker that started processing
        // but has not completed the delivery.
        NotificationAttempt activeAttempt = new NotificationAttempt();
        activeAttempt.setNotificationId(notificationId);
        activeAttempt.setAttemptNumber(1);
        activeAttempt.setStatus(AttemptStatus.IN_PROGRESS);

        notificationAttemptRepository.saveAndFlush(activeAttempt);

        // Ensure the attempt timestamp is recent, so its lease is active.
        jdbcTemplate.update(
                "UPDATE notification_attempts SET attempted_at = ? WHERE id = ?",
                Timestamp.from(Instant.now()),
                activeAttempt.getId()
        );

        // Act: simulate RabbitMQ redelivering the notification.
        // The worker should encounter ALREADY_PROCESSING and schedule recovery.
        rabbitTemplate.convertAndSend(
                "",
                deliveryQueue,
                notificationId.toString()
        );

        // Assert: recovery message should enter the delayed recovery queue.
        await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> {
                    Integer recoveryQueueCount = rabbitTemplate.execute(
                            channel -> channel.queueDeclarePassive(
                                    "notification.recovery.queue"
                            ).getMessageCount()
                    );

                    assertNotNull(recoveryQueueCount);
                    assertTrue(recoveryQueueCount > 0);
                });

        // Assert: after the lease expires, recovery should trigger attempt 2.
        await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {

                    Notification updatedNotification =
                            notificationRepository.findById(notificationId)
                                    .orElseThrow();

                    assertEquals(
                            NotificationStatus.SENT,
                            updatedNotification.getStatus()
                    );

                    List<NotificationAttempt> attempts =
                            notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(
                                            notificationId
                                    );

                    assertEquals(2, attempts.size());

                    assertEquals(1, attempts.get(0).getAttemptNumber());
                    assertEquals(
                            AttemptStatus.FAILED,
                            attempts.get(0).getStatus()
                    );

                    assertEquals(2, attempts.get(1).getAttemptNumber());
                    assertEquals(
                            AttemptStatus.SUCCESS,
                            attempts.get(1).getStatus()
                    );
                });

        // Verify exactly one email was delivered.
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    JsonNode response = restTemplate.getForObject(
                            "http://localhost:8025/api/v1/search?query="
                                    + URLEncoder.encode(
                                    uniqueSubject,
                                    StandardCharsets.UTF_8
                            ),
                            JsonNode.class
                    );

                    assertNotNull(response);

                    JsonNode messages = response.path("messages");

                    assertEquals(1, messages.size());
                    assertTrue(response.toString().contains(uniqueSubject));
                });
    }



    @Test
    void shouldNotAllowStaleWorkerFailureToOverwriteSuccessfulDelivery()
            throws Exception {

        // Arrange: create a pending notification.
        Notification notification = createPendingEmailNotification();
        Long notificationId = notification.getId();
        String uniqueSubject = notification.getSubject();

        CountDownLatch firstEmailSendStarted = new CountDownLatch(1);
        CountDownLatch allowFirstEmailToFail = new CountDownLatch(1);
        CountDownLatch secondEmailSendCompleted = new CountDownLatch(1);

        AtomicInteger emailInvocationCount = new AtomicInteger(0);

        // Control the two SMTP operations.
        doAnswer(invocation -> {

            int invocationNumber = emailInvocationCount.incrementAndGet();

            if (invocationNumber == 1) {

                // Worker A: pause its SMTP operation.
                firstEmailSendStarted.countDown();

                if (!allowFirstEmailToFail.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Timed out waiting to release the first email send");
                }

                // Worker A fails after its lease has expired
                // and Worker B has completed successfully.
                throw new RuntimeException(
                        "Late SMTP failure from stale worker");
            }

            // Worker B: perform the real SMTP send to Mailpit.
            Object result = invocation.callRealMethod();

            secondEmailSendCompleted.countDown();

            return result;

        }).when(emailSender).sendEmail(
                anyString(),
                anyString(),
                anyString(),
                anyString()
        );

        try {

            // Act 1: publish the first message.
            rabbitTemplate.convertAndSend(
                    "",
                    deliveryQueue,
                    notificationId.toString()
            );

            // Wait until Worker A reaches the SMTP operation.
            assertTrue(
                    firstEmailSendStarted.await(10, TimeUnit.SECONDS),
                    "First worker did not reach the email sender"
            );

            // Expire Worker A's lease.
            jdbcTemplate.update(
                    "UPDATE notification_attempts SET attempted_at = ? " +
                            "WHERE notification_id = ? AND attempt_number = 1",
                    Timestamp.from(Instant.now().minus(Duration.ofMinutes(3))),
                    notificationId
            );

            // Act 2: publish another message.
            // Worker B should now start Attempt 2.
            rabbitTemplate.convertAndSend(
                    "",
                    deliveryQueue,
                    notificationId.toString()
            );

            // Wait until Worker B successfully sends the email.
            assertTrue(
                    secondEmailSendCompleted.await(10, TimeUnit.SECONDS),
                    "Second worker did not complete the email send"
            );

        } finally {
            // Always release Worker A, even if an assertion fails.
            allowFirstEmailToFail.countDown();
        }

        // Act 3: Worker A resumes and reports its late SMTP failure.

        // Assert: the notification remains SENT and both attempts
        // have the expected final states.
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {

                    Notification updatedNotification =
                            notificationRepository.findById(notificationId)
                                    .orElseThrow();

                    assertEquals(
                            NotificationStatus.SENT,
                            updatedNotification.getStatus()
                    );

                    List<NotificationAttempt> attempts =
                            notificationAttemptRepository
                                    .findByNotificationIdOrderByAttemptNumberAsc(
                                            notificationId
                                    );

                    assertEquals(2, attempts.size());

                    // Attempt 1 must retain its lease-expiration failure.
                    assertEquals(1, attempts.get(0).getAttemptNumber());
                    assertEquals(AttemptStatus.FAILED, attempts.get(0).getStatus());

                    assertEquals(
                            "Attempt lease expired before delivery completed.",
                            attempts.get(0).getErrorMessage()
                    );

                    // Attempt 2 must remain successful.
                    assertEquals(2, attempts.get(1).getAttemptNumber());
                    assertEquals(AttemptStatus.SUCCESS, attempts.get(1).getStatus());
                });

        // Assert: exactly one email was delivered to Mailpit.
        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {

                    JsonNode response = restTemplate.getForObject(
                            "http://localhost:8025/api/v1/search?query="
                                    + URLEncoder.encode(
                                    uniqueSubject,
                                    StandardCharsets.UTF_8
                            ),
                            JsonNode.class
                    );

                    assertNotNull(response);

                    JsonNode messages = response.path("messages");

                    assertEquals(1, messages.size());
                    assertTrue(response.toString().contains(uniqueSubject));
                    assertTrue(
                            response.toString().contains(
                                    "integration-test@example.com"
                            )
                    );
                });
    }



    // -----------Notification marked as FAILED if PENDING integration tests ---------->

    @Test
    @Transactional
    void shouldMarkPendingNotificationAsFailed() {
        Notification notification = createPendingEmailNotification();

        int updatedRows = notificationRepository
                .markAsFailedIfPending(notification.getId());

        assertEquals(1, updatedRows);

        Notification updatedNotification = notificationRepository
                .findById(notification.getId())
                .orElseThrow();

        assertEquals(NotificationStatus.FAILED, updatedNotification.getStatus());
    }

    @Test
    @Transactional
    void shouldNotMarkSentNotificationAsFailed() {
        Notification notification = createPendingEmailNotification();
        notification.setStatus(NotificationStatus.SENT);
        notification = notificationRepository.saveAndFlush(notification);

        int updatedRows = notificationRepository
                .markAsFailedIfPending(notification.getId());

        assertEquals(0, updatedRows);

        Notification updatedNotification = notificationRepository
                .findById(notification.getId())
                .orElseThrow();

        assertEquals(NotificationStatus.SENT, updatedNotification.getStatus());
    }

    @Test
    @Transactional
    void shouldNotMarkSuppressedNotificationAsFailed() {
        Notification notification = createPendingEmailNotification();
        notification.setStatus(NotificationStatus.SUPPRESSED);
        notification = notificationRepository.saveAndFlush(notification);

        int updatedRows = notificationRepository
                .markAsFailedIfPending(notification.getId());

        assertEquals(0, updatedRows);

        Notification updatedNotification = notificationRepository
                .findById(notification.getId())
                .orElseThrow();

        assertEquals(NotificationStatus.SUPPRESSED, updatedNotification.getStatus());
    }

    @Test
    @Transactional
    void shouldNotMarkAlreadyFailedNotificationAsFailedAgain() {
        Notification notification = createPendingEmailNotification();
        notification.setStatus(NotificationStatus.FAILED);
        notification = notificationRepository.saveAndFlush(notification);

        int updatedRows = notificationRepository
                .markAsFailedIfPending(notification.getId());

        assertEquals(0, updatedRows);

        Notification updatedNotification = notificationRepository
                .findById(notification.getId())
                .orElseThrow();

        assertEquals(NotificationStatus.FAILED, updatedNotification.getStatus());
    }




    private Notification createPendingEmailNotification() {

        Notification notification = new Notification();

        notification.setSubject(
                "Delivery Integration Test - " + UUID.randomUUID()
        );

        notification.setRecipient("integration-test@example.com");
        notification.setMessage("This is a delivery workflow integration test.");
        notification.setHtmlMessage("<h1>Delivery Workflow Integration Test</h1>");

        notification.setTenantId(1L);
        notification.setUserId(null);

        notification.setStatus(NotificationStatus.PENDING);
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setCreatedAt(Instant.now());

        return notificationRepository.saveAndFlush(notification);
    }

    @TestConfiguration
    static class TestRabbitTopology {

        @Bean
        Declarables rabbitTopology(
                @Value("${notification.rabbitmq.queue}") String deliveryQueueName) {

            DirectExchange deliveryExchange =
                    new DirectExchange("notification.exchange", true, false);

            DirectExchange recoveryExchange =
                    new DirectExchange("notification.recovery.exchange", true, false);

            Queue deliveryQueue =
                    QueueBuilder.durable(deliveryQueueName).build();

            Queue recoveryQueue =
                    QueueBuilder.durable("notification.recovery.queue")
                            .withArgument(
                                    "x-dead-letter-exchange",
                                    "notification.exchange"
                            )
                            .withArgument(
                                    "x-dead-letter-routing-key",
                                    "notification.delivery"
                            )
                            .build();

            Binding deliveryBinding =
                    BindingBuilder.bind(deliveryQueue)
                            .to(deliveryExchange)
                            .with("notification.delivery");

            Binding recoveryBinding =
                    BindingBuilder.bind(recoveryQueue)
                            .to(recoveryExchange)
                            .with("notification.recovery");

            return new Declarables(
                    deliveryExchange,
                    recoveryExchange,
                    deliveryQueue,
                    recoveryQueue,
                    deliveryBinding,
                    recoveryBinding
            );
        }

        @Bean
        RestTemplate restTemplate() {
            return new RestTemplate();
        }
    }

}

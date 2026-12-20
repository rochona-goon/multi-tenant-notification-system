package io.github.rochona.notificationsystem.integration;

import io.github.rochona.notificationsystem.notification.enums.NotificationChannel;
import io.github.rochona.notificationsystem.notification.enums.NotificationStatus;
import io.github.rochona.notificationsystem.notification.exception.NotificationNotFoundException;
import io.github.rochona.notificationsystem.notification.model.Notification;
import io.github.rochona.notificationsystem.notification.repository.NotificationAttemptQueryRepository;
import io.github.rochona.notificationsystem.notification.repository.NotificationRepository;
import io.github.rochona.notificationsystem.notification.service.NotificationService;
import io.github.rochona.notificationsystem.notification.service.NotificationServiceImpl;
import io.github.rochona.notificationsystem.preference.exception.PreferenceDoesNotExistException;
import io.github.rochona.notificationsystem.preference.model.Preference;
import io.github.rochona.notificationsystem.preference.repository.PreferenceRepository;
import io.github.rochona.notificationsystem.preference.service.PreferenceService;
import io.github.rochona.notificationsystem.preference.service.PreferenceServiceImpl;
import io.github.rochona.notificationsystem.template.dto.TemplateRequestDto;
import io.github.rochona.notificationsystem.template.exception.TemplateNotFoundException;
import io.github.rochona.notificationsystem.template.model.Template;
import io.github.rochona.notificationsystem.template.repository.TemplateRepository;
import io.github.rochona.notificationsystem.template.service.TemplateRenderer;
import io.github.rochona.notificationsystem.template.service.TemplateService;
import io.github.rochona.notificationsystem.template.service.TemplateServiceImpl;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import io.github.rochona.notificationsystem.tenant.repository.TenantRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(
        replace = AutoConfigureTestDatabase.Replace.NONE
)
@Import({
        NotificationServiceImpl.class,
        TemplateServiceImpl.class,
        PreferenceServiceImpl.class,
        NotificationAttemptQueryRepository.class

})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TenantIsolationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private TemplateRepository templateRepository;

    @Autowired
    private PreferenceRepository preferenceRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TemplateService templateService;

    @MockitoBean
    private TemplateRenderer templateRenderer;

    @Autowired
    private PreferenceService preferenceService;

    private Tenant tenantA;
    private Tenant tenantB;

    @BeforeEach
    void setUp() {
        // Clean up in foreign-key-safe order.
        notificationRepository.deleteAll();
        templateRepository.deleteAll();
        preferenceRepository.deleteAll();
        tenantRepository.deleteAll();

        tenantA = createTenant("Tenant A");
        tenantB = createTenant("Tenant B");
    }

    private Tenant createTenant(String name) {
        Tenant tenant = new Tenant();
        tenant.setName(name);
        tenant.setApiKeyHash(UUID.randomUUID().toString());

        return tenantRepository.saveAndFlush(tenant);
    }

    @Test
    void shouldPreventCrossTenantNotificationAccess() {

        // Arrange: Create a notification belonging to Tenant B.
        Notification notification = new Notification();
        notification.setTenant(tenantB);
        notification.setSubject("Tenant B notification");
        notification.setMessage("Private message");
        notification.setRecipient("tenant-b@example.com");
        notification.setChannel(NotificationChannel.EMAIL);
        notification.setStatus(NotificationStatus.PENDING);


        Notification savedNotification = notificationRepository.saveAndFlush(notification);

        Long notificationId = savedNotification.getId();

        // Act + Assert: Tenant A cannot retrieve Tenant B's notification.
        assertThrows(
                NotificationNotFoundException.class,
                () -> notificationService.getNotificationById(notificationId, tenantA)
        );

        // Act + Assert: Tenant A cannot delete Tenant B's notification.
        assertThrows(
                NotificationNotFoundException.class,
                () -> notificationService.deleteNotificationById(notificationId, tenantA)
        );

        // Verify: Tenant B's notification still exists.
        assertTrue(notificationRepository.existsById(notificationId));
    }

    @Test
    void shouldPreventCrossTenantTemplateAccess() {

        // Arrange: Create a template owned by Tenant B.
        Template template = new Template();
        template.setTenant(tenantB);
        template.setName("welcome-email");
        template.setSubject("Welcome");
        template.setBodyText("Welcome to our platform");
        template.setBodyHtml("<h1>Welcome</h1>");
        template.setActive(true);

        Template savedTemplate = templateRepository.saveAndFlush(template);
        Long templateId = savedTemplate.getId();

        // Prepare an update request from Tenant A.
        TemplateRequestDto request = new TemplateRequestDto();
        request.setName("hacked-template");
        request.setSubject("Modified subject");
        request.setBodyText("Modified body");
        request.setBodyHtml("<h1>Modified</h1>");

        // Act & Assert: Tenant A cannot update Tenant B's template.
        assertThrows(
                TemplateNotFoundException.class,
                () -> templateService.updateTemplateById(
                        templateId, request, tenantA
                )
        );

        // Act & Assert: Tenant A cannot deactivate Tenant B's template.
        assertThrows(
                TemplateNotFoundException.class,
                () -> templateService.updateTemplateStatus(
                        templateId, false, tenantA
                )
        );

        // Verify: Tenant B's template remains unchanged.
        Template unchangedTemplate = templateRepository.findById(templateId)
                .orElseThrow();

        assertEquals("welcome-email", unchangedTemplate.getName());
        assertEquals("Welcome", unchangedTemplate.getSubject());
        assertTrue(unchangedTemplate.isActive());
    }

    @Test
    void shouldPreventCrossTenantPreferenceAccess() {

        // Arrange: Create a preference belonging to Tenant B.
        Preference preference = new Preference();
        preference.setTenant(tenantB);
        preference.setUserId("user-123");
        preference.setEmailEnabled(false);
        preference.setSmsEnabled(true);
        preference.setPushEnabled(false);

        Preference savedPreference = preferenceRepository.saveAndFlush(preference);

        // Act & Assert: Tenant A cannot retrieve Tenant B's preference.
        assertThrows(
                PreferenceDoesNotExistException.class,
                () -> preferenceService.getPreference(tenantA.getId(), "user-123")
        );

        // Act: Tenant A attempts to delete Tenant B's preference.
        preferenceService.deletePreference(tenantA.getId(), "user-123");

        // Assert: Tenant B's preference still exists and remains unchanged.
        Preference unchangedPreference = preferenceRepository
                .findByTenant_IdAndUserId(tenantB.getId(), "user-123")
                .orElseThrow();

        assertEquals(savedPreference.getId(), unchangedPreference.getId());
        assertFalse(unchangedPreference.isEmailEnabled());
        assertTrue(unchangedPreference.isSmsEnabled());
        assertFalse(unchangedPreference.isPushEnabled());
    }
}
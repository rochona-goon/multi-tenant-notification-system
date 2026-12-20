package io.github.rochona.notificationsystem.integration;

import io.github.rochona.notificationsystem.notification.enums.NotificationChannel;
import io.github.rochona.notificationsystem.notification.enums.NotificationStatus;
import io.github.rochona.notificationsystem.notification.model.Notification;
import io.github.rochona.notificationsystem.notification.repository.NotificationRepository;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import io.github.rochona.notificationsystem.tenant.repository.TenantRepository;
import io.github.rochona.notificationsystem.tenant.security.ApiKeyHasher;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureMockMvc
@Testcontainers
class NotificationTenantIsolationHttpIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4-management");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {

        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);

        registry.add("spring.rabbitmq.host", rabbit::getHost);
        registry.add("spring.rabbitmq.port", rabbit::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbit::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbit::getAdminPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private ApiKeyHasher apiKeyHasher;

    private String tenantAApiKey;

    private Tenant tenantB;

    @BeforeEach
    void setUp() {

        notificationRepository.deleteAll();
        tenantRepository.deleteAll();

        // Generate raw API keys for both tenants.
        tenantAApiKey = "tenant-a-test-api-key";
        String tenantBApiKey = "tenant-b-test-api-key";

        // Store only their hashes.
        Tenant tenantA = createTenant(
                "Tenant A",
                apiKeyHasher.hashApiKey(tenantAApiKey)
        );

        tenantB = createTenant(
                "Tenant B",
                apiKeyHasher.hashApiKey(tenantBApiKey)
        );
    }

    private Tenant createTenant(String name, String apiKeyHash) {

        Tenant tenant = new Tenant();
        tenant.setName(name);
        tenant.setApiKeyHash(apiKeyHash);

        return tenantRepository.saveAndFlush(tenant);
    }

    @Test
    void shouldReturnNotFoundWhenTenantAccessesAnotherTenantsNotification()
            throws Exception {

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

        // Act + Assert: Tenant A attempts to access Tenant B's notification.
        mockMvc.perform(get("/notifications/{id}", notificationId)
                                .header("X-API-KEY", tenantAApiKey))
                .andExpect(status().isNotFound());

        // Verify: The notification still exists.
        assertTrue(notificationRepository.existsById(notificationId));
    }
}
package io.github.rochona.notificationsystem.tenant.security;

import io.github.rochona.notificationsystem.tenant.dto.TenantRegistrationResponse;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import io.github.rochona.notificationsystem.tenant.service.TenantService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
//import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ApiKeyAuthenticationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantService tenantService;

    @Test
    void shouldReturn401WhenApiKeyIsMissing() throws Exception {

        mockMvc.perform(get("/notifications"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldReturn401WhenApiKeyIsInvalid() throws Exception {

        mockMvc.perform(get("/notifications")
                        .header("X-API-KEY", "invalid-api-key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldAllowRequestWhenApiKeyIsValid() throws Exception {

        Tenant tenant = new Tenant();
        tenant.setId(1L);
        tenant.setName("Integration Test Tenant");

        String rawApiKey = "valid-integration-api-key";

        // Register a tenant using the actual service
        TenantRegistrationResponse registrationResponse =
                tenantService.registerTenant("Integration Test Tenant");

        rawApiKey = registrationResponse.getApiKey();

        mockMvc.perform(get("/notifications")
                        .header("X-API-KEY", rawApiKey))
                .andExpect(status().isOk());
    }

    @Test
    void shouldAllowTenantSignupWithoutApiKey() throws Exception {

        String requestBody = """
            {
                "tenantName": "Public Signup Integration Test"
            }
            """;

        mockMvc.perform(post("/tenants/signUp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isCreated());
    }

    @Test
    void shouldAllowActuatorHealthWithoutApiKey() throws Exception {

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }
}
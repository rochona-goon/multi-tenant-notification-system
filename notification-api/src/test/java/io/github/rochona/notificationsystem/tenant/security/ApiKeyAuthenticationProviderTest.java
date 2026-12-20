package io.github.rochona.notificationsystem.tenant.security;

import io.github.rochona.notificationsystem.tenant.exception.InvalidApiKeyException;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import io.github.rochona.notificationsystem.tenant.service.TenantAuthenticationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import static org.junit.jupiter.api.Assertions.*;
        import static org.mockito.Mockito.*;

class ApiKeyAuthenticationProviderTest {

    private TenantAuthenticationService tenantAuthenticationService;
    private ApiKeyAuthenticationProvider authenticationProvider;

    @BeforeEach
    void setUp() {
        tenantAuthenticationService = mock(TenantAuthenticationService.class);

        authenticationProvider =
                new ApiKeyAuthenticationProvider(tenantAuthenticationService);
    }

    @Test
    void shouldAuthenticateTenantWhenApiKeyIsValid() {

        // Arrange
        String rawApiKey = "valid-api-key";

        Tenant tenant = new Tenant();
        tenant.setId(1L);

        when(tenantAuthenticationService.authenticate(rawApiKey))
                .thenReturn(tenant);

        TenantAuthenticationToken authenticationToken = new TenantAuthenticationToken(rawApiKey);

        // Act
        Authentication result = authenticationProvider.authenticate(authenticationToken);

        // Assert
        assertNotNull(result);
        assertTrue(result.isAuthenticated());
        assertSame(tenant, result.getPrincipal());
        assertNull(result.getCredentials());

        verify(tenantAuthenticationService).authenticate(rawApiKey);
    }

    @Test
    void shouldThrowBadCredentialsExceptionWhenApiKeyIsInvalid() {

        // Arrange
        String rawApiKey = "invalid-api-key";

        when(tenantAuthenticationService.authenticate(rawApiKey))
                .thenThrow(new InvalidApiKeyException("Invalid API key"));

        TenantAuthenticationToken authenticationToken = new TenantAuthenticationToken(rawApiKey);

        // Act & Assert
        BadCredentialsException exception = assertThrows(
                BadCredentialsException.class,
                () -> authenticationProvider.authenticate(authenticationToken)
        );

        assertEquals("Invalid API key", exception.getMessage());

        verify(tenantAuthenticationService).authenticate(rawApiKey);
    }

    @Test
    void shouldSupportTenantAuthenticationToken() {

        // Act
        boolean result = authenticationProvider.supports(TenantAuthenticationToken.class);

        // Assert
        assertTrue(result);
    }

    @Test
    void shouldNotSupportUsernamePasswordAuthenticationToken() {

        // Act
        boolean result = authenticationProvider.supports(UsernamePasswordAuthenticationToken.class);

        // Assert
        assertFalse(result);
    }
}

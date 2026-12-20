package io.github.rochona.notificationsystem.tenant.security;

import io.github.rochona.notificationsystem.tenant.model.Tenant;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;

import static org.junit.jupiter.api.Assertions.*;
        import static org.mockito.Mockito.*;

class ApiKeyAuthenticationFilterTest {

    private AuthenticationManager authManager;
    private AuthenticationEntryPoint entryPoint;
    private ApiKeyAuthenticationFilter authenticationFilter;

    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() {
        authManager = mock(AuthenticationManager.class);
        entryPoint = mock(AuthenticationEntryPoint.class);

        authenticationFilter = new ApiKeyAuthenticationFilter(authManager, entryPoint);

        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        filterChain = mock(FilterChain.class);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldAuthenticateRequestWhenApiKeyIsValid() throws Exception {

        // Arrange
        String rawApiKey = "valid-api-key";

        Tenant tenant = new Tenant();
        tenant.setId(1L);

        Authentication authenticatedToken = new TenantAuthenticationToken(tenant);

        when(request.getHeader("X-API-KEY"))
                .thenReturn(rawApiKey);

        when(authManager.authenticate(any(TenantAuthenticationToken.class)))
                .thenReturn(authenticatedToken);

        // Act
        authenticationFilter.doFilter(request, response, filterChain);

        // Assert
        Authentication result = SecurityContextHolder.getContext().getAuthentication();

        assertNotNull(result);
        assertTrue(result.isAuthenticated());
        assertSame(tenant, result.getPrincipal());

        verify(authManager).authenticate(any(TenantAuthenticationToken.class));

        verify(filterChain).doFilter(request, response);

        verifyNoInteractions(entryPoint);
    }

    @Test
    void shouldRejectRequestWhenApiKeyIsInvalid() throws Exception {

        // Arrange
        String rawApiKey = "invalid-api-key";

        when(request.getHeader("X-API-KEY"))
                .thenReturn(rawApiKey);

        when(authManager.authenticate(any(TenantAuthenticationToken.class)))
                .thenThrow(new BadCredentialsException("Invalid API key"));

        // Act
        authenticationFilter.doFilterInternal(request, response, filterChain);

        // Assert
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        verify(entryPoint).commence(eq(request), eq(response), any(BadCredentialsException.class));

        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void shouldContinueFilterChainWhenApiKeyIsMissing() throws Exception {

        // Arrange
        when(request.getHeader("X-API-KEY"))
                .thenReturn(null);

        // Act
        authenticationFilter.doFilterInternal(request, response, filterChain);

        // Assert
        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(authManager);
        verifyNoInteractions(entryPoint);
    }

    @Test
    void shouldContinueFilterChainWhenApiKeyIsBlank() throws Exception {

        // Arrange
        when(request.getHeader("X-API-KEY"))
                .thenReturn("   ");

        // Act
        authenticationFilter.doFilterInternal(request, response, filterChain);

        // Assert
        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(authManager);
        verifyNoInteractions(entryPoint);
    }
}

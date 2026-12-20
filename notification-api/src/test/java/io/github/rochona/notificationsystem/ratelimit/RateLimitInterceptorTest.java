package io.github.rochona.notificationsystem.ratelimit;

import io.github.rochona.notificationsystem.config.RateLimitProperties;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RateLimitInterceptorTest {

    private RateLimiterService rateLimiterService;
    private RateLimitInterceptor rateLimitInterceptor;
    private RateLimitProperties rateLimitProperties;


    private HttpServletRequest request;
    private HttpServletResponse response;

    private RateLimitProperties.Policy tenantPolicy;


    @BeforeEach
    void setUp() {
        rateLimiterService = mock(RateLimiterService.class);

        rateLimitProperties = new RateLimitProperties();
        tenantPolicy = new RateLimitProperties.Policy();
        tenantPolicy.setCapacity(5);
        tenantPolicy.setRefillTokens(5);
        tenantPolicy.setRefillDuration(Duration.ofMinutes(1));
        rateLimitProperties.setTenant(tenantPolicy);

        rateLimitInterceptor = new RateLimitInterceptor(rateLimiterService, rateLimitProperties);

        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldAllowRequestWhenTenantIsWithinRateLimit() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setId(1L);

        authenticateTenant(tenant);

        when(rateLimiterService.isAllowed("TENANT:1", tenantPolicy))
                .thenReturn(true);

        boolean result = rateLimitInterceptor.preHandle(
                request, response, new Object()
        );

        assertThat(result).isTrue();

        verify(rateLimiterService).isAllowed("TENANT:1", tenantPolicy);
        verify(response, never()).sendError(anyInt(), anyString());
    }

    @Test
    void shouldRejectRequestWhenTenantExceedsRateLimit() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setId(1L);

        authenticateTenant(tenant);

        when(rateLimiterService.isAllowed("TENANT:1", tenantPolicy))
                .thenReturn(false);

        boolean result = rateLimitInterceptor.preHandle(
                request, response, new Object()
        );

        assertThat(result).isFalse();

        verify(rateLimiterService).isAllowed("TENANT:1", tenantPolicy);
        verify(response).sendError(
                429,
                "Rate limit exceeded. Please try again later."
        );
    }

    @Test
    void shouldRejectRequestWhenTenantIsNotAuthenticated() throws Exception {
        SecurityContextHolder.clearContext();

        boolean result = rateLimitInterceptor.preHandle(request, response, new Object());

        assertThat(result).isFalse();

        verifyNoInteractions(rateLimiterService);

        verify(response).sendError(401, "Tenant authentication required");
    }

    private void authenticateTenant(Tenant tenant) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();

        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        tenant, null, AuthorityUtils.NO_AUTHORITIES));

        SecurityContextHolder.setContext(context);
    }
}

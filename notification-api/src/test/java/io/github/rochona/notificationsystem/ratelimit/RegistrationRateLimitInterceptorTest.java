package io.github.rochona.notificationsystem.ratelimit;

import io.github.rochona.notificationsystem.config.RateLimitProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RegistrationRateLimitInterceptorTest {

    private RateLimiterService rateLimiterService;
    private RateLimitProperties rateLimitProperties;
    private RegistrationRateLimitInterceptor registrationRateLimitInterceptor;

    private HttpServletRequest request;
    private HttpServletResponse response;

    private RateLimitProperties.Policy registrationPolicy;

    @BeforeEach
    void setUp() {
        rateLimiterService = mock(RateLimiterService.class);

        rateLimitProperties = new RateLimitProperties();

        registrationPolicy = new RateLimitProperties.Policy();
        registrationPolicy.setCapacity(5);
        registrationPolicy.setRefillTokens(5);
        registrationPolicy.setRefillDuration(Duration.ofMinutes(1));

        rateLimitProperties.setRegistration(registrationPolicy);

        registrationRateLimitInterceptor =
                new RegistrationRateLimitInterceptor(
                        rateLimiterService,
                        rateLimitProperties
                );

        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
    }

    @Test
    void shouldAllowRegistrationWhenIpIsWithinRateLimit() throws Exception {
        String clientIp = "192.168.1.10";
        String bucketKey = "IP:" + clientIp;

        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn(clientIp);

        when(rateLimiterService.isAllowed(bucketKey, registrationPolicy))
                .thenReturn(true);

        boolean result = registrationRateLimitInterceptor.preHandle(
                request, response, new Object()
        );

        assertThat(result).isTrue();

        verify(rateLimiterService).isAllowed(bucketKey, registrationPolicy);
        verify(response, never()).sendError(anyInt(), anyString());
    }

    @Test
    void shouldRejectRegistrationWhenIpExceedsRateLimit() throws Exception {
        String clientIp = "192.168.1.10";
        String bucketKey = "IP:" + clientIp;

        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn(clientIp);

        when(rateLimiterService.isAllowed(bucketKey, registrationPolicy))
                .thenReturn(false);

        boolean result = registrationRateLimitInterceptor.preHandle(
                request, response, new Object()
        );

        assertThat(result).isFalse();

        verify(rateLimiterService).isAllowed(bucketKey, registrationPolicy);
        verify(response).sendError(
                429,
                "Registration rate limit exceeded. Please try again later."
        );
    }

    @Test
    void shouldSkipRateLimitingForNonPostRequests() throws Exception {
        when(request.getMethod()).thenReturn("GET");

        boolean result = registrationRateLimitInterceptor.preHandle(
                request, response, new Object()
        );

        assertThat(result).isTrue();

        verifyNoInteractions(rateLimiterService);
        verify(response, never()).sendError(anyInt(), anyString());
    }
}

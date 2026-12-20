package io.github.rochona.notificationsystem.ratelimit;

import io.github.rochona.notificationsystem.config.RateLimitProperties;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class RateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiterService rateLimiterService;
    private final RateLimitProperties rateLimitProperties;

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler) throws IOException {

//        Tenant tenant = (Tenant) request.getAttribute("authenticatedTenant");

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null || !authentication.isAuthenticated()) {
            response.sendError(
                    HttpStatus.UNAUTHORIZED.value(),
                    "Tenant authentication required"
            );
            return false;
        }

        Tenant tenant = (Tenant) authentication.getPrincipal();

        String bucketKey = "TENANT:" + tenant.getId();

        boolean allowed = rateLimiterService.isAllowed(bucketKey, rateLimitProperties.getTenant());

        if (!allowed) {
            response.sendError(
                    HttpStatus.TOO_MANY_REQUESTS.value(),
                    "Rate limit exceeded. Please try again later."
            );
            return false;
        }

        return true;
    }
}

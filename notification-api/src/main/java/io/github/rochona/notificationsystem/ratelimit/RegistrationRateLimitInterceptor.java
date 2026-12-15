package io.github.rochona.notificationsystem.ratelimit;

import io.github.rochona.notificationsystem.config.RateLimitProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class RegistrationRateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiterService rateLimiterService;
    private final RateLimitProperties rateLimitProperties;

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler) throws IOException {

        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }

        String clientIp = request.getRemoteAddr();
        String bucketKey = "IP:" + clientIp;

        boolean allowed = rateLimiterService.isAllowed(bucketKey, rateLimitProperties.getRegistration());

        if (!allowed) {
            response.sendError(
                    HttpStatus.TOO_MANY_REQUESTS.value(),
                    "Registration rate limit exceeded. Please try again later."
            );
            return false;
        }

        return true;
    }
}

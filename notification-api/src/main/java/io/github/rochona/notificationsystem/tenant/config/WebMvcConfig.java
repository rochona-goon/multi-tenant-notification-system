package io.github.rochona.notificationsystem.tenant.config;

import io.github.rochona.notificationsystem.ratelimit.RateLimitInterceptor;
import io.github.rochona.notificationsystem.ratelimit.RegistrationRateLimitInterceptor;
import io.github.rochona.notificationsystem.tenant.security.TenantAuthenticationInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final TenantAuthenticationInterceptor tenantAuthenticationInterceptor;
    private final RateLimitInterceptor rateLimitInterceptor;
    private final RegistrationRateLimitInterceptor registrationRateLimitInterceptor;

    private static final String[] PROTECTED_PATHS = {
            "/notifications",
            "/notifications/**",
            "/templates",
            "/templates/**",
            "/preferences",
            "/preferences/**"
    };


    @Override
    public void addInterceptors(InterceptorRegistry registry){
        registry.addInterceptor(tenantAuthenticationInterceptor)
                .addPathPatterns(PROTECTED_PATHS);


        registry.addInterceptor(rateLimitInterceptor)
                .addPathPatterns(PROTECTED_PATHS);


        registry.addInterceptor(registrationRateLimitInterceptor)
                .addPathPatterns("/tenants/signUp");
    }
}

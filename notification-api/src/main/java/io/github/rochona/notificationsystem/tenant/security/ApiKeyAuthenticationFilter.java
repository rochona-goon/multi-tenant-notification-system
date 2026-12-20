package io.github.rochona.notificationsystem.tenant.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private final AuthenticationManager authManager; //  Implementation is hidden - Controlled by Spring Security
    private final AuthenticationEntryPoint entryPoint;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        // Extract raw api key from request header
        String rawApiKey = request.getHeader("X-API-KEY");

        if(rawApiKey == null || rawApiKey.isBlank()){
            filterChain.doFilter(request, response);
            return;
        }

        try {
            // Creating a new unauthenticated token with the rawApiKey
            TenantAuthenticationToken authToken = new TenantAuthenticationToken(rawApiKey);

            // Authenticating the token
            Authentication authentication = authManager.authenticate(authToken); // Delegates request to ApiKeyAuthenticationProvider

            // Set authenticated token in security context holder
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);


        }catch (AuthenticationException exception){
            // Clear security context holder content
            SecurityContextHolder.clearContext();

            entryPoint.commence(request, response, exception);

            return;

        }

        // move ahead
        filterChain.doFilter(request, response);
    }
}

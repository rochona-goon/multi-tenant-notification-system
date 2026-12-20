package io.github.rochona.notificationsystem.tenant.security;

import io.github.rochona.notificationsystem.tenant.exception.InvalidApiKeyException;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import io.github.rochona.notificationsystem.tenant.service.TenantAuthenticationService;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ApiKeyAuthenticationProvider implements AuthenticationProvider {

    private final TenantAuthenticationService tenantAuthenticationService;

    @Override
    public @Nullable Authentication authenticate(Authentication authentication) throws AuthenticationException {
        String rawApiKey = (String) authentication.getCredentials();

        try{
            // Gets the existing tenant from DB
            Tenant tenant = tenantAuthenticationService.authenticate(rawApiKey);
            return new TenantAuthenticationToken(tenant);

        }catch (InvalidApiKeyException exception){
            throw new BadCredentialsException(exception.getMessage());
        }
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return TenantAuthenticationToken.class.isAssignableFrom(authentication);
    }
}

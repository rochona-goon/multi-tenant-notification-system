package io.github.rochona.notificationsystem.tenant.security;

import io.github.rochona.notificationsystem.tenant.model.Tenant;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;

import java.util.Collection;


public class TenantAuthenticationToken extends AbstractAuthenticationToken {

    private final Object principal;
    private final Object credentials;

    // Constructor for unauthenticated request
    public TenantAuthenticationToken(String apiKey) {
        super((Collection<? extends GrantedAuthority>) null);

        this.principal = null;
        this.credentials = apiKey;

        setAuthenticated(false);
    }

    // Constructor for authenticated tenant
    protected TenantAuthenticationToken(Tenant tenant) {
        super(AuthorityUtils.NO_AUTHORITIES);

        this.principal = tenant;
        this.credentials = null;

        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return credentials;
    }

    @Override
    public Object getPrincipal() {
        return principal;
    }
}

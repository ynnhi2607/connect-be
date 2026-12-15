package com.connect.identity.security;

import com.connect.identity.application.ExternalIdentityService;
import com.connect.identity.application.ExternalLogin;
import com.connect.identity.application.IdentityException;
import com.connect.identity.domain.User;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Turns a validated OIDC login (signature, issuer, audience, nonce already checked by Spring Security)
 * into a local principal, either signing in/up or linking to the current account.
 */
@Component
class AppOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private final OidcUserService delegate = new OidcUserService();
    private final ExternalIdentityService externalIdentities;
    private final Clock clock;

    AppOidcUserService(ExternalIdentityService externalIdentities, Clock clock) {
        this.externalIdentities = externalIdentities;
        this.clock = clock;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest userRequest) {
        OidcUser oidcUser = delegate.loadUser(userRequest);
        String provider = userRequest.getClientRegistration().getRegistrationId();
        var login = new ExternalLogin(provider, oidcUser.getSubject(), oidcUser.getEmail(),
                Boolean.TRUE.equals(oidcUser.getEmailVerified()), oidcUser.getFullName());

        var intent = OidcLinkIntent.consume(currentRequest(), provider, clock);
        try {
            User user = intent.isPresent()
                    ? externalIdentities.link(intent.get().userId(), login)
                    : signIn(login);
            return new AppOidcUser(user.getId(), oidcUser.getIdToken(), oidcUser.getUserInfo());
        } catch (IdentityException e) {
            throw new OAuth2AuthenticationException(new OAuth2Error(e.code()), e.getMessage());
        }
    }

    /** A first-time login racing with itself (double click) loses on the PK; the retry then finds it. */
    private User signIn(ExternalLogin login) {
        try {
            return externalIdentities.signIn(login);
        } catch (DataIntegrityViolationException raceLost) {
            return externalIdentities.signIn(login);
        }
    }

    private static HttpServletRequest currentRequest() {
        return ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
    }
}

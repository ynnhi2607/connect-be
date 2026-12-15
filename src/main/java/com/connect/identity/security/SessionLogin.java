package com.connect.identity.security;

import com.connect.identity.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Component;

/** Establishes an authenticated server-side session from the JSON API (the SPA has no login form post). */
@Component
public class SessionLogin {

    private final AuthenticationManager authenticationManager;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final SecurityContextRepository contextRepository;
    private final Clock clock;
    private final SecurityContextHolderStrategy holder = SecurityContextHolder.getContextHolderStrategy();

    SessionLogin(AuthenticationManager authenticationManager, SessionAuthenticationStrategy sessionStrategy,
            SecurityContextRepository contextRepository, Clock clock) {
        this.authenticationManager = authenticationManager;
        this.sessionStrategy = sessionStrategy;
        this.contextRepository = contextRepository;
        this.clock = clock;
    }

    /**
     * Verifies credentials and starts a session.
     *
     * @throws org.springframework.security.authentication.BadCredentialsException for any failure, without
     *                                                                             revealing whether the email exists
     */
    public CurrentUser login(String email, String password, HttpServletRequest request,
            HttpServletResponse response) {
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(email, password));
        sessionStrategy.onAuthentication(authentication, request, response);
        // The strategy discards the pre-login CSRF token; issue the replacement in this response so the
        // SPA's next unsafe request does not fail with 403.
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken rotated) {
            rotated.getToken();
        }
        SecurityContext context = holder.createEmptyContext();
        context.setAuthentication(authentication);
        holder.setContext(context);
        contextRepository.saveContext(context, request, response);
        return (CurrentUser) authentication.getPrincipal();
    }

    /** Remembers, for the next OIDC callback in this session, that the user wants to link a provider. */
    public void requestLink(CurrentUser user, String provider, HttpServletRequest request) {
        OidcLinkIntent.store(request.getSession(), user.id(), provider, clock);
    }
}

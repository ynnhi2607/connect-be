package com.connect.api.identity;

import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserProfile;
import com.connect.api.security.SessionLogin;
import com.connect.api.ratelimit.RateLimited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.stream.StreamSupport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
class AuthController {

    private final AccountService accounts;
    private final SessionLogin sessionLogin;
    private final List<AuthDtos.ProviderResponse> providers;

    AuthController(AccountService accounts, SessionLogin sessionLogin,
            ObjectProvider<ClientRegistrationRepository> registrations) {
        this.accounts = accounts;
        this.sessionLogin = sessionLogin;
        this.providers = registrations.getIfAvailable() instanceof InMemoryClientRegistrationRepository repository
                ? StreamSupport.stream(repository.spliterator(), false)
                        .map(ClientRegistration::getRegistrationId)
                        .map(id -> new AuthDtos.ProviderResponse(id, "/oauth2/authorization/" + id))
                        .toList()
                : List.of();
    }

    @GetMapping("/csrf")
    @Operation(summary = "Issue the CSRF token (also set as the XSRF-TOKEN cookie)")
    AuthDtos.CsrfResponse csrf(@Parameter(hidden = true) CsrfToken token) {
        return new AuthDtos.CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @GetMapping("/providers")
    @Operation(summary = "External identity providers available for sign-in")
    List<AuthDtos.ProviderResponse> providers() {
        return providers;
    }

    @PostMapping("/register")
    @RateLimited(value = "auth-register", scope = RateLimited.Scope.IP)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a password account and start a session")
    UserProfile register(@Valid @RequestBody AuthDtos.RegisterRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        accounts.register(body.email(), body.displayName(), body.password());
        var user = sessionLogin.login(body.email(), body.password(), request, response);
        return accounts.profile(user.id());
    }

    @PostMapping("/login")
    @RateLimited(value = "auth-login", scope = RateLimited.Scope.IP)
    @Operation(summary = "Sign in with email and password and start a session")
    UserProfile login(@Valid @RequestBody AuthDtos.LoginRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        var user = sessionLogin.login(body.email(), body.password(), request, response);
        return accounts.profile(user.id());
    }
}

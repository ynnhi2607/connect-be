package com.connect.api.identity;

import com.connect.api.security.CurrentUser;
import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserProfile;
import com.connect.api.security.SessionLogin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "Me")
class MeController {

    private static final String PROVIDER = "[a-z0-9-]{1,32}";

    private final AccountService accounts;
    private final SessionLogin sessionLogin;

    MeController(AccountService accounts, SessionLogin sessionLogin) {
        this.accounts = accounts;
        this.sessionLogin = sessionLogin;
    }

    @GetMapping
    @Operation(summary = "The signed-in user's profile and linked identities")
    UserProfile me(@AuthenticationPrincipal CurrentUser user) {
        return accounts.profile(user.id());
    }

    record UsernameChange(@NotBlank @Size(max = 33) String username) {
    }

    @PutMapping("/username")
    @Operation(summary = "Change the username (2-32 of a-z 0-9 _ .); 409 username_taken if someone has it")
    UserProfile changeUsername(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody UsernameChange body) {
        return accounts.changeUsername(user.id(), body.username());
    }

    @PostMapping("/identities/{provider}/link")
    @Operation(summary = "Start linking an external identity; the browser must then navigate to authorizationUrl")
    AuthDtos.LinkResponse link(@AuthenticationPrincipal CurrentUser user,
            @PathVariable @Pattern(regexp = PROVIDER) String provider, HttpServletRequest request) {
        sessionLogin.requestLink(user, provider, request);
        return new AuthDtos.LinkResponse("/oauth2/authorization/" + provider);
    }

    @DeleteMapping("/identities/{provider}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Unlink an external identity (refused if it is the only sign-in method)")
    void unlink(@AuthenticationPrincipal CurrentUser user,
            @PathVariable @Pattern(regexp = PROVIDER) String provider) {
        accounts.unlink(user.id(), provider);
    }
}

package com.connect.api.identity;

import com.connect.api.security.CurrentUser;
import com.connect.core.identity.AccountService;
import com.connect.core.identity.AvatarService;
import com.connect.core.identity.dto.UserProfile;
import com.connect.api.security.SessionLogin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
    private final AvatarService avatars;
    private final SessionLogin sessionLogin;

    MeController(AccountService accounts, AvatarService avatars, SessionLogin sessionLogin) {
        this.accounts = accounts;
        this.avatars = avatars;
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

    record DisplayNameChange(@NotBlank @Size(max = 80) String displayName) {
    }

    @PutMapping("/display-name")
    @Operation(summary = "Change the display name shown to others (1-80 characters, trimmed)")
    UserProfile changeDisplayName(@AuthenticationPrincipal CurrentUser user,
            @Valid @RequestBody DisplayNameChange body) {
        return accounts.changeDisplayName(user.id(), body.displayName());
    }

    @PutMapping(value = "/avatar", consumes = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE, "image/webp"})
    @Operation(summary = "Upload a profile picture (PNG, JPEG or WebP, at most 256 KB; the raw image is the body)",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = {
                    @Content(mediaType = "image/webp", schema = @Schema(type = "string", format = "binary")),
                    @Content(mediaType = MediaType.IMAGE_PNG_VALUE, schema = @Schema(type = "string", format = "binary")),
                    @Content(mediaType = MediaType.IMAGE_JPEG_VALUE, schema = @Schema(type = "string", format = "binary"))}))
    UserProfile changeAvatar(@AuthenticationPrincipal CurrentUser user, HttpServletRequest request) throws IOException {
        // Read at most one byte past the limit so an oversized upload is rejected without buffering it.
        byte[] image;
        try (InputStream body = request.getInputStream()) {
            image = body.readNBytes(AvatarService.MAX_BYTES + 1);
        }
        return avatars.change(user.id(), request.getContentType(), image);
    }

    @DeleteMapping("/avatar")
    @Operation(summary = "Remove the profile picture")
    UserProfile removeAvatar(@AuthenticationPrincipal CurrentUser user) {
        return avatars.remove(user.id());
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

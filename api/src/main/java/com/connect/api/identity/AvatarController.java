package com.connect.api.identity;

import com.connect.core.identity.AvatarService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

/**
 * Serves profile pictures to signed-in users. Clients cache them briefly and revalidate with the ETag
 * (the avatar version), so a new picture shows up within a minute without re-downloading unchanged ones.
 */
@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "Me")
class AvatarController {

    private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofMinutes(1)).cachePrivate();

    private final AvatarService avatars;

    AvatarController(AvatarService avatars) {
        this.avatars = avatars;
    }

    @GetMapping("/{userId}/avatar")
    @Operation(summary = "A user's profile picture; 404 when they have none")
    @ApiResponse(responseCode = "200", description = "The image",
            content = @Content(mediaType = "image/*", schema = @Schema(type = "string", format = "binary")))
    ResponseEntity<byte[]> avatar(@PathVariable UUID userId, WebRequest request) {
        return avatars.find(userId)
                .map(avatar -> {
                    String etag = "\"" + avatar.version() + "\"";
                    if (request.checkNotModified(etag)) {
                        return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(CACHE).<byte[]>build();
                    }
                    return ResponseEntity.ok()
                            .contentType(MediaType.parseMediaType(avatar.contentType()))
                            .eTag(etag)
                            .cacheControl(CACHE)
                            .header("X-Content-Type-Options", "nosniff")
                            .header("Content-Security-Policy", "default-src 'none'; sandbox")
                            .body(avatar.image());
                })
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CACHE).build());
    }
}

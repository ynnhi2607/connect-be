package com.connect.api.voice;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * LiveKit access tokens: JWTs signed with HMAC-SHA256 using the API secret, carrying a {@code video}
 * grant. Join tokens are scoped to one room and one identity (the user id) and expire quickly; admin
 * tokens authorise room-service calls from the backend only.
 */
@Component
class LiveKitTokens {

    private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();

    private final VoiceProperties properties;
    private final JsonMapper json;
    private final Clock clock;

    LiveKitTokens(VoiceProperties properties, JsonMapper json, Clock clock) {
        this.properties = properties;
        this.json = json;
        this.clock = clock;
    }

    /** May join one room, publish (microphone, camera, screen) and subscribe; no data messages. */
    String join(String room, UUID userId, String displayName) {
        Map<String, Object> video = new LinkedHashMap<>();
        video.put("room", room);
        video.put("roomJoin", true);
        video.put("canPublish", true);
        video.put("canSubscribe", true);
        video.put("canPublishData", false);
        Map<String, Object> claims = claims(userId.toString(), properties.tokenTtl().toSeconds(), video);
        claims.put("name", displayName);
        return sign(claims);
    }

    /** Backend-only token for the room service (list, remove, delete). */
    String admin(String room) {
        Map<String, Object> video = new LinkedHashMap<>();
        video.put("roomList", true);
        video.put("roomCreate", true);
        video.put("roomAdmin", true);
        if (room != null) {
            video.put("room", room);
        }
        return sign(claims("connect-backend", 60, video));
    }

    Instant expiryOfJoin() {
        return clock.instant().plus(properties.tokenTtl());
    }

    private Map<String, Object> claims(String subject, long ttlSeconds, Map<String, Object> video) {
        long now = clock.instant().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", properties.apiKey());
        claims.put("sub", subject);
        claims.put("nbf", now - 5);
        claims.put("exp", now + ttlSeconds);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("video", video);
        return claims;
    }

    private String sign(Map<String, Object> claims) {
        String header = encode(Map.of("alg", "HS256", "typ", "JWT"));
        String payload = encode(claims);
        String signingInput = header + "." + payload;
        return signingInput + "." + BASE64URL.encodeToString(hmac(properties.apiSecret(), signingInput));
    }

    private String encode(Object value) {
        return BASE64URL.encodeToString(json.writeValueAsBytes(value));
    }

    static byte[] hmac(String secret, String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

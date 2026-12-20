package com.connect.api.calls;

import io.swagger.v3.oas.annotations.media.Schema;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * ICE servers for {@code RTCPeerConnection}. TURN credentials follow the "TURN REST API" scheme that
 * coturn implements with {@code use-auth-secret}: username {@code <expiry>:<userId>}, password
 * {@code base64(HMAC-SHA1(secret, username))}. They expire, are tied to the user and the shared secret
 * never leaves the server, so a leaked credential cannot be used to relay traffic indefinitely.
 */
@Component
public class IceServers {

    /** One entry of {@code RTCConfiguration.iceServers}. */
    public record IceServer(
            List<String> urls,
            @Schema(types = {"string", "null"}, description = "TURN only") String username,
            @Schema(types = {"string", "null"}, description = "TURN only") String credential) {
    }

    /** @param ttlSeconds refetch before the TURN credentials expire */
    public record IceConfiguration(List<IceServer> iceServers, long ttlSeconds) {
    }

    private final CallProperties properties;
    private final Clock clock;

    IceServers(CallProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public IceConfiguration forUser(UUID userId) {
        List<IceServer> servers = new ArrayList<>();
        if (!properties.stunUrls().isEmpty()) {
            servers.add(new IceServer(properties.stunUrls(), null, null));
        }
        if (properties.turnEnabled()) {
            long expiry = clock.instant().plus(properties.credentialTtl()).getEpochSecond();
            String username = expiry + ":" + userId;
            servers.add(new IceServer(properties.turnUrls(), username, credential(properties.turnSecret(), username)));
        }
        return new IceConfiguration(servers, properties.credentialTtl().toSeconds());
    }

    static String credential(String secret, String username) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

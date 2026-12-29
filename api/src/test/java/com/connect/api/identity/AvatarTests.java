package com.connect.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.connect.api.support.IntegrationTest;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class AvatarTests extends IntegrationTest {

    private static final byte[] PNG = withSignature(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'}, 64);

    @Test
    void anUploadedPictureIsServedToOthersAndCanBeRemoved() {
        Session ana = signUp("Ana");
        Session bob = signUp("Bob");
        String path = "/api/v1/users/" + ana.userId() + "/avatar";
        bob.browser().get(path).assertStatus(404);

        var profile = ana.browser().putBytes("/api/v1/me/avatar", PNG, "image/png").assertStatus(200).json();
        assertThat(profile.get("avatarVersion").isNumber()).isTrue();

        var served = bob.browser().get(path).assertStatus(200);
        assertThat(served.header("Content-Type")).hasValue("image/png");
        assertThat(served.header("ETag")).hasValue("\"" + profile.get("avatarVersion").asLong() + "\"");
        assertThat(served.header("X-Content-Type-Options")).hasValue("nosniff");

        var removed = ana.browser().exchange("DELETE", "/api/v1/me/avatar", null, java.util.Map.of())
                .assertStatus(200).json();
        assertThat(removed.get("avatarVersion").isNull()).isTrue();
        bob.browser().get(path).assertStatus(404);
    }

    @Test
    void onlyRealImagesWithinTheLimitAreAccepted() {
        Session ana = signUp("Ana");
        assertThat(ana.browser().putBytes("/api/v1/me/avatar", "<svg onload=alert(1)>".getBytes(), "image/png")
                .assertStatus(422).json().get("code").asString()).isEqualTo("invalid_avatar");
        assertThat(ana.browser().putBytes("/api/v1/me/avatar", PNG, "image/jpeg")
                .assertStatus(422).json().get("code").asString()).isEqualTo("invalid_avatar");
        assertThat(ana.browser().putBytes("/api/v1/me/avatar", withSignature(PNG, 300 * 1024), "image/png")
                .assertStatus(422).json().get("code").asString()).isEqualTo("avatar_too_large");
        ana.browser().putBytes("/api/v1/me/avatar", PNG, "image/svg+xml").assertStatus(415);
    }

    private static byte[] withSignature(byte[] signature, int length) {
        byte[] image = Arrays.copyOf(signature, length);
        Arrays.fill(image, signature.length, length, (byte) 7);
        return image;
    }
}

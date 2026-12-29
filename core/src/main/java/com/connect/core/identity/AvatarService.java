package com.connect.core.identity;

import com.connect.core.identity.dto.Avatar;
import com.connect.core.identity.dto.UserProfile;
import com.connect.core.identity.exception.IdentityException;
import com.connect.core.identity.repository.AvatarRepository;
import java.time.Clock;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Profile pictures. The image type is taken from the file's own signature, never trusted from the
 * request, and must match what the client declared: only PNG, JPEG and WebP are stored and served.
 */
@Service
public class AvatarService {

    /** The web client uploads a 256px square (a few dozen KB); this leaves room for other clients. */
    public static final int MAX_BYTES = 256 * 1024;

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};

    private final AvatarRepository avatars;
    private final AccountService accounts;
    private final Clock clock;

    public AvatarService(AvatarRepository avatars, AccountService accounts, Clock clock) {
        this.avatars = avatars;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional
    public UserProfile change(UUID userId, String declaredType, byte[] image) {
        if (image.length > MAX_BYTES) {
            throw IdentityException.avatarTooLarge();
        }
        String detected = detectType(image).orElseThrow(IdentityException::invalidAvatar);
        if (!detected.equals(normalize(declaredType))) {
            throw IdentityException.invalidAvatar();
        }
        accounts.profile(userId); // the user must exist
        avatars.save(userId, detected, image, clock.instant());
        return accounts.profile(userId);
    }

    @Transactional
    public UserProfile remove(UUID userId) {
        avatars.delete(userId);
        return accounts.profile(userId);
    }

    @Transactional(readOnly = true)
    public Optional<Avatar> find(UUID userId) {
        return avatars.find(userId);
    }

    static Optional<String> detectType(byte[] image) {
        if (startsWith(image, PNG)) {
            return Optional.of("image/png");
        }
        if (startsWith(image, JPEG)) {
            return Optional.of("image/jpeg");
        }
        boolean webp = image.length >= 12
                && image[0] == 'R' && image[1] == 'I' && image[2] == 'F' && image[3] == 'F'
                && image[8] == 'W' && image[9] == 'E' && image[10] == 'B' && image[11] == 'P';
        return webp ? Optional.of("image/webp") : Optional.empty();
    }

    private static boolean startsWith(byte[] image, byte[] signature) {
        return image.length >= signature.length && Arrays.equals(image, 0, signature.length, signature, 0, signature.length);
    }

    private static String normalize(String declaredType) {
        if (declaredType == null) {
            return "";
        }
        String type = declaredType.split(";", 2)[0].strip().toLowerCase();
        return "image/jpg".equals(type) ? "image/jpeg" : type;
    }
}

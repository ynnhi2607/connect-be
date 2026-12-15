package com.connect.identity.security;

import com.connect.identity.CurrentUser;
import java.util.UUID;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

/** Principal for external (OIDC) sign-ins, carrying the local user id. */
final class AppOidcUser extends DefaultOidcUser implements CurrentUser {

    private final UUID id;

    AppOidcUser(UUID id, OidcIdToken idToken, OidcUserInfo userInfo) {
        super(AppUserDetails.AUTHORITIES, idToken, userInfo, IdTokenClaimNames.SUB);
        this.id = id;
    }

    @Override
    public UUID id() {
        return id;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AppOidcUser that && super.equals(that) && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + id.hashCode();
    }
}

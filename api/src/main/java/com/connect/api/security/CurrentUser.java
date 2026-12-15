package com.connect.api.security;

import java.util.UUID;

/**
 * The authenticated actor, independent of how they signed in (password or external identity).
 * Other modules resolve it with {@code @AuthenticationPrincipal CurrentUser user} and must never take
 * a user id from the request body.
 */
public interface CurrentUser {

    UUID id();
}

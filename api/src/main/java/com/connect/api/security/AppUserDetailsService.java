package com.connect.api.security;

import com.connect.core.identity.AccountService;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;

@Component
class AppUserDetailsService implements UserDetailsService {

    private final AccountService accounts;

    AppUserDetailsService(AccountService accounts) {
        this.accounts = accounts;
    }

    /**
     * Accounts without a password (external identity only) are reported as "not found" so the
     * authentication provider runs its constant-time dummy check and returns the same generic error.
     */
    @Override
    public UserDetails loadUserByUsername(String email) {
        return accounts.passwordCredentials(email)
                .map(credentials -> new AppUserDetails(credentials.userId(), credentials.email(),
                        credentials.passwordHash()))
                .orElseThrow(() -> new UsernameNotFoundException("No password account"));
    }
}

package io.github.prottayray.guardian.spring.internal.security;

import io.github.prottayray.guardian.spring.RunOwnerProvider;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolderStrategy;

// The user whom Spring Security has found before.
public final class AuthenticatedUser implements RunOwnerProvider {

    private final SecurityContextHolderStrategy contexts;

    public AuthenticatedUser(SecurityContextHolderStrategy contexts) {
        this.contexts = contexts;
    }

    @Override
    public Optional<String> ownerOf(HttpServletRequest request) {
        Authentication authentication = contexts.getContext().getAuthentication();
        boolean isSignedIn = authentication != null
                && authentication.isAuthenticated()
                // Spring Security gives this to everybody who is not signed in.
                && !(authentication instanceof AnonymousAuthenticationToken);
        return isSignedIn ? Optional.ofNullable(authentication.getName()) : Optional.empty();
    }
}

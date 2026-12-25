package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.spring.RunOwnerProvider;
import io.github.prottayray.guardian.spring.internal.security.AuthenticatedUser;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;

/** Finds the signed-in user. Only loaded when Spring Security is there. */
final class SecurityFactory {

    private SecurityFactory() {}

    static RunOwnerProvider authenticatedUser(BeanFactory beans) {
        // Spring Security uses the bean too, when an application has one.
        return new AuthenticatedUser(beans.getBeanProvider(SecurityContextHolderStrategy.class)
                .getIfUnique(SecurityContextHolder::getContextHolderStrategy));
    }
}

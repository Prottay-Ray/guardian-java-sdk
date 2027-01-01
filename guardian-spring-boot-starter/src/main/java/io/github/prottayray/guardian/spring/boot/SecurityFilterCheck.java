package io.github.prottayray.guardian.spring.boot;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.web.servlet.AbstractFilterRegistrationBean;

/*
 * Makes sure that Spring Security finds the user before Guardian asks for them. Otherwise everybody would be nobody,
 * and every run would be open to everybody with its cookie. Runs before the application accepts requests.
 */
final class SecurityFilterCheck implements SmartInitializingSingleton {

    // Spring Security always uses this name for its filter.
    private static final String SECURITY_FILTER = "springSecurityFilterChain";

    private static final String BEGIN = "is authenticated-user, but the filter of Spring Security ";

    private final ListableBeanFactory beans;
    private final AbstractFilterRegistrationBean<?> guardianFilter;

    SecurityFilterCheck(ListableBeanFactory beans, AbstractFilterRegistrationBean<?> guardianFilter) {
        this.beans = beans;
        this.guardianFilter = guardianFilter;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<AbstractFilterRegistrationBean<?>> registrations =
                beans.getBeanProvider(AbstractFilterRegistrationBean.class).stream()
                        .<AbstractFilterRegistrationBean<?>>map(registration -> registration)
                        .filter(this::isForSpringSecurity)
                        .toList();
        PropertyChecker checker = new PropertyChecker();
        if (registrations.stream().noneMatch(AbstractFilterRegistrationBean::isEnabled)) {
            checker.report(
                    OwnerConfiguration.PROPERTY,
                    BEGIN + "is not registered, so nobody would ever be signed in. Switch Spring Security on, or remove"
                            + " the property and declare a bean of RunOwnerProvider");
        } else if (registrations.stream().noneMatch(this::isBeforeGuardian)) {
            checker.report(
                    OwnerConfiguration.PROPERTY,
                    BEGIN
                            + "does not run before the one of Guardian for every request, so Guardian would not see who is"
                            + " signed in. Set spring.security.filter.order to a number below "
                            + guardianFilter.getOrder() + ", such as the default -100, and keep request in"
                            + " spring.security.filter.dispatcher-types");
        }
        checker.requireNoProblems();
    }

    private boolean isForSpringSecurity(AbstractFilterRegistrationBean<?> registration) {
        return SECURITY_FILTER.equals(registration.getFilterName())
                || beans.containsBean(SECURITY_FILTER)
                        && beans.getBean(SECURITY_FILTER).equals(registration.getFilter());
    }

    private boolean isBeforeGuardian(AbstractFilterRegistrationBean<?> registration) {
        return registration.isEnabled()
                && registration.getOrder() < guardianFilter.getOrder()
                && !registration.isMatchAfter()
                && registration.determineDispatcherTypes().contains(DispatcherType.REQUEST);
    }
}

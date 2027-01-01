package io.github.prottayray.guardian.spring.internal.health;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

public final class SpringBoot4Health implements HealthIndicator {

    private final GuardianHealth guardian;

    public SpringBoot4Health(GuardianHealth guardian) {
        this.guardian = guardian;
    }

    @Override
    public Health health() {
        GuardianHealth.Report report = guardian.report();
        return (report.works() ? Health.up() : Health.unknown())
                .withDetails(report.details())
                .build();
    }
}

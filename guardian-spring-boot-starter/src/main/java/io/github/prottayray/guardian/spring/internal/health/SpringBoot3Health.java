package io.github.prottayray.guardian.spring.internal.health;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;

public final class SpringBoot3Health implements HealthIndicator {

    private final GuardianHealth guardian;

    public SpringBoot3Health(GuardianHealth guardian) {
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

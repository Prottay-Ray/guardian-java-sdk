package io.github.prottayray.guardian.spring.internal.health;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

public record SpringBoot4Health(GuardianHealth guardian) implements HealthIndicator {

    @Override
    public Health health() {
        GuardianHealth.Report report = guardian.report();
        return (report.works() ? Health.up() : Health.unknown())
                .withDetails(report.details())
                .build();
    }
}

package io.github.prottayray.guardian.spring.internal.health;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;

/** Shows the state of Guardian in the health endpoint of Spring Boot 3. */
public record SpringBoot3Health(GuardianHealth guardian) implements HealthIndicator {

    @Override
    public Health health() {
        GuardianHealth.Report report = guardian.report();
        return (report.works() ? Health.up() : Health.unknown())
                .withDetails(report.details())
                .build();
    }
}

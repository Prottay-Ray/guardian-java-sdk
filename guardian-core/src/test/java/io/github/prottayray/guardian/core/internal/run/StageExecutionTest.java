package io.github.prottayray.guardian.core.internal.run;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StageExecutionTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");

    @Test
    void whenRunIsAlmostThirtyDaysOld_thenNoStageCanRenewItBeyondThat() {
        FlowVersion version = version();
        Instant startedAt = NOW.minus(Duration.ofDays(30)).plusSeconds(10);
        Run run = new Run(
                "id",
                version.id(),
                "2",
                1,
                0,
                false,
                startedAt,
                NOW,
                NOW.plusSeconds(60),
                NOW.plusSeconds(90),
                null,
                Map.of());

        Run next = new StageExecution(version, version.stage("2").orElseThrow(), run, null, null, false, false)
                .succeed(Map.of(), NOW)
                .orElseThrow();

        assertThat(next.startedAt()).isEqualTo(startedAt);
        assertThat(next.expiresAt()).isEqualTo(NOW.plusSeconds(10));
    }

    private static FlowVersion version() {
        return new TestConfiguration(flow(1).stage("book")
                        .stage("edit", "ttlMs", "60000", "repeatMax", "null")
                        .connect(2, 2)
                        .stage("confirm")
                        .build())
                .current()
                .orElseThrow()
                .flows()
                .get(0)
                .version(SampleFlow.id(1))
                .orElseThrow();
    }
}

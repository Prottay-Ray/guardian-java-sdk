package io.github.prottayray.guardian.core.internal.cookie;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class RequestCookiesTest {

    private final AtomicInteger reads = new AtomicInteger();

    @Test
    void whenSeveralFlowsNeedCookies_thenTheyAreReadOnceAndTogetherWithTheSize() {
        RequestCookies cookies = RequestCookies.readWhenNeeded(
                () -> {
                    reads.incrementAndGet();
                    return Map.of("a", "b");
                },
                () -> reads.addAndGet(10));
        assertThat(reads).hasValue(0);

        assertThat(cookies.guardianCookies()).containsEntry("a", "b");
        assertThat(reads).as("also the size").hasValue(11);

        assertThat(cookies.guardianCookies()).containsEntry("a", "b");
        assertThat(cookies.headersSize()).isEqualTo(10);
        assertThat(reads).hasValue(11);
    }

    // A server can fail only for the first one who asks.
    @ParameterizedTest
    @MethodSource("io.github.prottayray.guardian.fixture.DefectKinds#all")
    void whenReadingFails_thenItFailsForEveryFlowAndIsNotTriedAgain(Runnable defect) {
        RequestCookies cookies = RequestCookies.readWhenNeeded(Map::of, () -> {
            if (reads.incrementAndGet() == 1) {
                defect.run();
            }
            return 0;
        });

        assertThatThrownBy(cookies::guardianCookies).hasMessage("This is a defect");
        assertThatThrownBy(cookies::guardianCookies).hasRootCauseMessage("This is a defect");
        assertThatThrownBy(cookies::headersSize).hasRootCauseMessage("This is a defect");
        assertThat(reads).hasValue(1);
    }
}

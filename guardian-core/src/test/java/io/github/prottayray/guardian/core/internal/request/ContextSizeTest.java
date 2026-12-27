package io.github.prottayray.guardian.core.internal.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The limit of a cookie counts its name and its encrypted value. */
class ContextSizeTest {

    private static final int LARGEST = 3_800;
    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");

    private final RunCookies cookies =
            new RunCookies(new CookieSettings(null, true, 4_096, 7_168), TestKeys.ring("k1"), new KeyScope(1, null));
    private final ContextSize contextSize = new ContextSize(cookies, 16_384);

    @Test
    void whenCookieHasTheLargestSize_thenItIsWrittenAndRead() {
        Sized largest = withSize(LARGEST);

        assertThatCode(() -> contextSize.requireFits(largest.flowId(), largest.run(), "stage"))
                .doesNotThrowAnyException();
        assertThat(sendBack(largest).run()).isEqualTo(largest.run());
    }

    @Test
    void whenCookieIsOneByteLarger_thenItIsNeitherWrittenNorRead() {
        Sized tooLarge = withSize(LARGEST + 1);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> contextSize.requireFits(tooLarge.flowId(), tooLarge.run(), "stage"))
                .withMessageContaining("It would have 3801 characters, and 3800 is the maximum");
        assertThat(sendBack(tooLarge).problem()).isEqualTo("its cookie is too long");
    }

    private FoundRun sendBack(Sized sized) {
        CookieChange cookie = cookies.set(sized.flowId(), sized.run(), NOW);
        assertThat((cookie.name() + cookie.value()).getBytes(StandardCharsets.UTF_8))
                .hasSize(sized.size());
        return cookies.find(
                new RequestCookies(Map.of(cookie.name(), cookie.value()), 0), Map.of(), sized.flowId(), NOW);
    }

    /** Encryption works in blocks, so the text alone does not reach every size. The name of the cookie does the rest. */
    private Sized withSize(int size) {
        for (long flowId = 1; flowId < Long.MAX_VALUE / 10; flowId *= 10) {
            for (int length = 2_000; length < 3_000; length++) {
                Run run = run("x".repeat(length));
                if (cookies.sizeOf(flowId, run) == size) {
                    return new Sized(flowId, run, size);
                }
            }
        }
        throw new AssertionError("No cookie has " + size + " characters");
    }

    private static Run run(String text) {
        return new Run(
                "id",
                SampleFlow.id(1),
                "2",
                1,
                0,
                false,
                NOW,
                NOW,
                NOW.plusSeconds(60),
                NOW.plusSeconds(90),
                null,
                Map.of("text", text));
    }

    private record Sized(long flowId, Run run, int size) {}
}

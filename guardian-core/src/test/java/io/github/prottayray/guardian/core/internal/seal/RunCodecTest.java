package io.github.prottayray.guardian.core.internal.seal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.Owner;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

// Instances with different versions of the SDK read the runs of each other.
class RunCodecTest {

    private static final Instant NOW = Instant.ofEpochMilli(1_000_000);
    private static final String WITHOUT_OWNER =
            "{\"f\":1,\"w\":7,\"e\":1,\"r\":\"id\",\"v\":\"00000000-0000-4000-8000-000000000001\",\"s\":\"2\",\"n\":1,\"i\":0,"
                    + "\"b\":1000000,\"t\":1000000,\"x\":1060000,\"z\":1090000,\"c\":{\"a\":5}}";
    private static final String WITH_OWNER = WITHOUT_OWNER.replace("\"c\":", "\"o\":\"abc\",\"c\":");

    private final RunCodec codec = new RunCodec(new KeyScope(1, null));

    @Test
    void whenRunHasNoOwner_thenItIsWrittenAsBeforeThereWereOwners() throws UnreadableRunException {
        assertThat(write(run(null))).isEqualTo(WITHOUT_OWNER);
        assertThat(read(WITHOUT_OWNER)).isEqualTo(run(null));
    }

    @Test
    void whenRunHasOwner_thenItIsReadWithIt() throws UnreadableRunException {
        assertThat(write(run(new Owner("abc")))).isEqualTo(WITH_OWNER);
        assertThat(read(WITH_OWNER)).isEqualTo(run(new Owner("abc"))).isNotEqualTo(run(new Owner("abd")));
    }

    // Before there were owners, the SDK read their runs in the same way as this.
    @Test
    void whenRunHasFieldOfLaterVersion_thenItIsIgnored() throws UnreadableRunException {
        assertThat(read(WITHOUT_OWNER.replace("\"c\":", "\"later\":true,\"c\":")))
                .isEqualTo(run(null));
    }

    @Test
    void whenOwnerIsPrinted_thenItsFingerprintIsMissing() {
        assertThat(new Owner("abc") + " " + run(new Owner("abc"))).doesNotContain("abc");
    }

    @Test
    void whenServiceHasAudience_thenOnlyItsOwnRunsAreRead() throws UnreadableRunException {
        RunCodec ofTeam = new RunCodec(new KeyScope(1, "team-a"));
        byte[] written = ofTeam.write(7, run(null));

        assertThat(ofTeam.read(7, written).run()).isEqualTo(run(null));
        for (KeyScope other : List.of(new KeyScope(1, "team-b"), new KeyScope(1, null), new KeyScope(2, "team-a"))) {
            assertRefused(other, 7, new String(written, StandardCharsets.UTF_8), "belongs to another flow");
        }
        assertRefused(new KeyScope(1, "team-a"), 8, new String(written, StandardCharsets.UTF_8), "another flow");
    }

    @Test
    void whenRunHasAnotherFormat_thenItIsRefusedWithoutShowingIt() {
        KeyScope scope = new KeyScope(1, null);

        assertRefused(scope, 7, WITHOUT_OWNER.replace("\"f\":1", "\"f\":2"), "another version of the Guardian SDK");
        assertRefused(scope, 7, WITHOUT_OWNER.replace("\"n\":1", "\"n\":\"x\""), "another version of the Guardian SDK");
    }

    private static void assertRefused(KeyScope scope, long flowId, String json, String message) {
        assertThatExceptionOfType(UnreadableRunException.class)
                .isThrownBy(() -> new RunCodec(scope).read(flowId, json.getBytes(StandardCharsets.UTF_8)))
                .withMessageContaining(message)
                .withNoCause();
    }

    private String write(Run run) {
        return new String(codec.write(7, run), StandardCharsets.UTF_8);
    }

    private Run read(String json) throws UnreadableRunException {
        return codec.read(7, json.getBytes(StandardCharsets.UTF_8)).run();
    }

    private static Run run(Owner owner) {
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
                owner,
                Map.of("a", 5L));
    }
}

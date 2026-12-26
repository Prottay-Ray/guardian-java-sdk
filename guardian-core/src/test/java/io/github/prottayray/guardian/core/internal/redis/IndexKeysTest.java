package io.github.prottayray.guardian.core.internal.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.key.MasterKey;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class IndexKeysTest {

    private static final ValueGroup PAYMENT = group("payment", "p-1");

    private static ValueGroup group(String name, Object... values) {
        return new ValueGroup(name, List.of(values));
    }

    private static IndexKeys keys(KeyRing ring, KeyScope scope) {
        return new IndexKeys(ring, scope, "test");
    }

    @Test
    void whenAnythingDiffers_thenNamesDiffer() {
        KeyRing ring = TestKeys.ring("k1");
        IndexKeys keys = keys(ring, new KeyScope(1, null));

        assertThat(Stream.concat(
                        Stream.of(
                                keys.active(SampleFlow.id(2), PAYMENT),
                                keys(ring, new KeyScope(2, null)).active(SampleFlow.id(1), PAYMENT)),
                        Stream.of(
                                        PAYMENT,
                                        group("order", "p-1"),
                                        group("a", "b", "c"),
                                        group("a", "bc"),
                                        group("a", "c", "b"),
                                        group("a", 1L),
                                        group("a", "1"),
                                        group("a", true),
                                        group("a", "true"))
                                .map(group -> keys.active(SampleFlow.id(1), group))))
                .doesNotHaveDuplicates();
    }

    @Test
    void whenInstancesUseDifferentActiveKeys_thenTheyFindTheNamesOfEachOther() {
        Map<String, MasterKey> both = Map.of("old", TestKeys.random(), "new", TestKeys.random());
        KeyScope scope = new KeyScope(1, "team");
        IndexKeys before = keys(new KeyRing(both, "old"), scope);
        IndexKeys after = keys(new KeyRing(both, "new"), scope);

        assertThat(before.active(SampleFlow.id(1), PAYMENT)).isNotEqualTo(after.active(SampleFlow.id(1), PAYMENT));
        assertThat(before.all(SampleFlow.id(1), PAYMENT)).contains(after.active(SampleFlow.id(1), PAYMENT));
        assertThat(after.all(SampleFlow.id(1), PAYMENT)).contains(before.active(SampleFlow.id(1), PAYMENT));
    }
}

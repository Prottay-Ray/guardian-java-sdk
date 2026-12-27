package io.github.prottayray.guardian.core.internal.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;

/** Checks that nobody can guess the ID of a run. */
final class RunIds {

    private static final int BITS = 128;
    // A random bit is the same in all of them with a probability of 2^-199.
    private static final int NUMBER = 200;

    private RunIds() {}

    /** Requires at least 128 bits that differ from one ID to the next. */
    static void requireRandom(Callable<String> newId) {
        Set<String> ids = new HashSet<>();
        BitSet everSet = new BitSet();
        BitSet everClear = new BitSet();
        for (int i = 0; i < NUMBER; i++) {
            byte[] id = Base64.getUrlDecoder().decode(next(newId, ids));
            BitSet bits = BitSet.valueOf(id);
            everSet.or(bits);
            bits.flip(0, id.length * Byte.SIZE);
            everClear.or(bits);
        }
        everSet.and(everClear);
        assertThat(ids).as("different IDs").hasSize(NUMBER);
        assertThat(everSet.cardinality()).as("random bits").isGreaterThanOrEqualTo(BITS);
    }

    private static String next(Callable<String> newId, Set<String> ids) {
        try {
            String id = newId.call();
            ids.add(id);
            return id;
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}

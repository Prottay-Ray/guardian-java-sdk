package io.github.prottayray.guardian.core.internal.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Set;

/** Checks that nobody can guess the ID of a run. */
final class RunIds {

    private static final int BITS = 128;
    // A random bit is the same in all of them with a probability of 2^-199.
    private static final int NUMBER = 200;

    private RunIds() {}

    /** Requires at least 128 bits that differ from one ID to the next. */
    static void requireRandom(Start start) throws RunLockException {
        Set<String> ids = new HashSet<>();
        BitSet everSet = new BitSet();
        BitSet everClear = new BitSet();
        for (int i = 0; i < NUMBER; i++) {
            String text = start.run();
            ids.add(text);
            byte[] id = Base64.getUrlDecoder().decode(text);
            BitSet bits = BitSet.valueOf(id);
            everSet.or(bits);
            bits.flip(0, id.length * Byte.SIZE);
            everClear.or(bits);
        }
        everSet.and(everClear);
        assertThat(ids).as("different IDs").hasSize(NUMBER);
        assertThat(everSet.cardinality()).as("random bits").isGreaterThanOrEqualTo(BITS);
    }

    /** Starts a run and returns its ID. */
    @FunctionalInterface
    interface Start {

        String run() throws RunLockException;
    }
}

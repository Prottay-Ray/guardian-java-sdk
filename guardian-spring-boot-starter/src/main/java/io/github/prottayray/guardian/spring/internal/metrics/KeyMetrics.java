package io.github.prottayray.guardian.spring.internal.metrics;

import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;

/** Shows which keys this application accepts, so that a new key only becomes active when every instance has it. */
public final class KeyMetrics {

    private KeyMetrics() {}

    /** The fingerprint is the one in the log. It says nothing about the key. */
    public static void show(KeyRing keyRing, MeterRegistry registry) {
        keyRing.fingerprints()
                .forEach((id, fingerprint) -> Gauge.builder("guardian.keys", () -> 1)
                        .description("1 for each key that this application accepts")
                        .tags(Tags.of("key_id", id, "fingerprint", fingerprint)
                                .and("active", Boolean.toString(id.equals(keyRing.activeId()))))
                        .register(registry));
    }
}

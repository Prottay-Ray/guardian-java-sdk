package io.github.prottayray.guardian.core.internal.key;

/** What a derived key is for. The names must never change, because they are part of the derivation. */
public enum KeyPurpose {
    /** Encrypts cookies, with 256 bits for the content and 256 bits for its authentication. */
    COOKIE("cookie", 64),
    /** Encrypts runs in Redis. Another key than for cookies, so that nobody can use one as the other. */
    RUN("run", 64),
    /** Hides the values by which lookups find a run. */
    INDEX("index", 32),
    /** Signs the saved configuration. */
    CONFIGURATION("configuration", 32),
    /** Shows whether two services have the same key. */
    FINGERPRINT("fingerprint", 6);

    private final String label;
    private final int bytes;

    KeyPurpose(String label, int bytes) {
        this.label = label;
        this.bytes = bytes;
    }

    String label() {
        return label;
    }

    int bytes() {
        return bytes;
    }
}

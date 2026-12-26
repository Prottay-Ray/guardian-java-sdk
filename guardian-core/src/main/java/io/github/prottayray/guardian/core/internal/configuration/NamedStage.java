package io.github.prottayray.guardian.core.internal.configuration;

/** What people see of a stage, also of one that cannot be checked. */
public interface NamedStage {

    /** Names the stage in its version. */
    String key();

    String name();
}

package io.github.prottayray.guardian.core.internal.run;

import java.time.Instant;

/**
 * When a request came, and what this instance knew then.
 *
 * @param now the time of this instance. For a run in the store, the time of the store counts instead
 * @param knowsAllVersions whether a version that this instance does not know is one that no run can have
 */
public record Moment(Instant now, boolean knowsAllVersions) {}

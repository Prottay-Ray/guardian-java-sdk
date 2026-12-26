package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;

/**
 * The saved configuration that an application started with.
 *
 * @param place where it is saved, for the log
 */
record UsedBackup(String place, Instant savedAt) {}

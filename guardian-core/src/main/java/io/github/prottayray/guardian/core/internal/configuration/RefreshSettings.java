package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;

/**
 * When the configuration is loaded.
 *
 * @param startupTimeout how long the first load is tried again before the application gives up. Shorter when there are
 *     saved flows
 * @param requiredAtStartup false to start without a configuration when the first load fails
 * @param hasServerSideStorage whether this application has a store for runs
 */
public record RefreshSettings(
        Duration interval, Duration startupTimeout, boolean requiredAtStartup, boolean hasServerSideStorage) {}

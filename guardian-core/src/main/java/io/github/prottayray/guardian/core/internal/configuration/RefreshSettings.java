package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.Set;

/*
 * startupTimeout: how long the first load is tried again before the application gives up. Shorter when there are saved
 *     flows
 * requiredAtStartup: false to start without a configuration when the first load fails
 * monitoredFlows: IDs of flows that this application never enforces
 */
public record RefreshSettings(
        Duration interval,
        Duration startupTimeout,
        boolean requiredAtStartup,
        boolean hasServerSideStorage,
        Set<Long> monitoredFlows) {}

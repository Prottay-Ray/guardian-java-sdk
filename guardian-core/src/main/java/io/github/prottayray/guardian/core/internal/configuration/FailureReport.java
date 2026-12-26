package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Writes to the log when guardian-server gives no configuration. One line for each problem, not for every refresh. */
final class FailureReport {

    private static final Logger LOG = LoggerFactory.getLogger(FailureReport.class);

    private final Duration interval;
    private Optional<Reason> reported = Optional.empty();
    // Empty when the current configuration came from guardian-server.
    private Optional<UsedBackup> usedBackup = Optional.empty();
    // The first refresh comes seconds after the start, when many instances can still keep guardian-server busy.
    private boolean isFirstRefresh;

    FailureReport(Duration interval) {
        this.interval = interval;
    }

    void startedFrom(UsedBackup backup) {
        usedBackup = Optional.of(backup);
    }

    void startSucceeded() {
        usedBackup = Optional.empty();
        reported = Optional.empty();
        isFirstRefresh = true;
    }

    void startFailed(ConfigurationLoadException exception, boolean hasConfiguration, Instant now) {
        if (usedBackup.isEmpty()) {
            refreshFailed(exception, hasConfiguration);
            return;
        }
        reported = Optional.of(exception.getReason());
        UsedBackup backup = usedBackup.get();
        LOG.error(
                "guardian-server gave this application no flows, so it uses those that were saved in {} at {}, {} hours"
                        + " ago. They are from the environment {}{}. Until this is solved, no change in the console has an effect here, also not switching a"
                        + " flow off. {}. {} Guardian tries again every {} seconds",
                backup.place(),
                backup.savedAt(),
                Duration.between(backup.savedAt(), now).toHours(),
                backup.environment(),
                backup.isOfThisCredential()
                        ? ""
                        : ". Guardian does not know whether the credential of this application got them. CHECK THAT THIS IS THE ENVIRONMENT OF THIS"
                                + " APPLICATION. To be sure, use different keys in each environment",
                exception.getMessage(),
                exception.getReason().advice(),
                interval.toSeconds());
    }

    void refreshSucceeded() {
        isFirstRefresh = false;
        usedBackup = Optional.empty();
        if (reported.isPresent()) {
            LOG.info("The Guardian configuration can be loaded again");
            reported = Optional.empty();
        }
    }

    void refreshFailed(ConfigurationLoadException exception, boolean hasConfiguration) {
        boolean canPass = isFirstRefresh && exception.getReason() == Reason.UNAVAILABLE;
        isFirstRefresh = false;
        if (canPass) {
            LOG.info(
                    "guardian-server did not answer the first refresh after the start. The flows of the start stay in"
                            + " use, and Guardian asks again in {} seconds at most. {}",
                    interval.toSeconds(),
                    exception.getMessage());
            return;
        }
        if (!reported.equals(Optional.of(exception.getReason()))) {
            reported = Optional.of(exception.getReason());
            LOG.warn(
                    "The Guardian configuration cannot be loaded. {} {}",
                    hasConfiguration
                            ? "The last valid one stays in use."
                            : "Requests are NOT checked until it can be loaded.",
                    exception.getMessage());
        }
    }
}

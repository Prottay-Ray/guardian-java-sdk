package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

// Decision 23 has the rules.
public final class RunOwners {

    private static final Logger LOG = LoggerFactory.getLogger(RunOwners.class);

    private final Caller caller;
    private final LimitedLog log;

    public RunOwners(Caller caller, LimitedLog log) {
        this.caller = caller;
        this.log = log;
    }

    // Returns why this is not possible, or null.
    @Nullable String identifyCaller(Flow flow) {
        try {
            caller.identify();
            return null;
        } catch (UnknownCallerException exception) {
            log.write(
                    LOG,
                    Level.ERROR,
                    "Requests of " + name(flow) + " cannot be checked, because " + exception.getMessage());
            return exception.getMessage();
        }
    }

    /*
     * Null when the caller can have the run. Otherwise the client must not learn that it exists. A lookup can use every
     * run, because a webhook has no user.
     */
    @Nullable Problem problemWith(Flow flow, Run run, boolean isLookedUp) {
        if (run.owner() == null) {
            return null;
        }
        if (!caller.isAsked()) {
            warnAboutMissingSetting(flow);
            return null;
        }
        if (caller.owner() == null) {
            return isLookedUp ? null : new Problem(Rule.OWNER, "its run belongs to a user, and nobody is signed in");
        }
        return caller.owner().equals(run.owner())
                ? null
                : new Problem(Rule.OWNER, "its run belongs to another user than the one who is signed in");
    }

    // Null for nobody.
    @Nullable Owner ofNewRun() {
        return caller.owner();
    }

    // A lookup gives the run to nobody, because everybody can guess a value.
    @Nullable Owner after(Run before, boolean isLookedUp) {
        return before.owner() != null || isLookedUp ? before.owner() : caller.owner();
    }

    private static String name(Flow flow) {
        return "flow \"" + flow.name() + "\" (ID " + flow.id() + ")";
    }

    private void warnAboutMissingSetting(Flow flow) {
        log.writeOnce(
                LOG,
                Level.WARN,
                "Runs of " + name(flow) + " belong to users, but this application does not"
                        + " say who its users are, so everybody who has a copy of one can use it here. All services of a"
                        + " flow need guardian.run.owner, or a RunOwnerProvider that returns the same names. This is"
                        + " logged only once");
    }
}

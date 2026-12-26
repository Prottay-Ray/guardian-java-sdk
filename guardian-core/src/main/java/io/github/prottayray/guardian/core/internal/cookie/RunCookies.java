package io.github.prottayray.guardian.core.internal.cookie;

import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunReference;
import io.github.prottayray.guardian.core.internal.seal.RunSeal;
import io.github.prottayray.guardian.core.internal.seal.UnreadableRunException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Keeps runs in encrypted cookies, one for each flow. */
public final class RunCookies {

    /** Longest name and value of one cookie. Browsers accept 4,096 characters with the attributes. */
    public static final int MAX_SIZE = 3_800;

    private final CookieSettings settings;
    private final RunSeal seal;

    public RunCookies(CookieSettings settings, KeyRing keyRing, KeyScope scope) {
        this.settings = settings;
        this.seal = new RunSeal(keyRing, KeyPurpose.COOKIE, scope);
    }

    /**
     * Finds the run of a flow. The problem that it returns is only for the log.
     *
     * @param values what expressions read as {@code request}. They only help to say why there is no cookie
     */
    public FoundRun find(RequestCookies request, Map<String, ?> values, long flowId, Instant now) {
        String name = settings.nameFor(flowId);
        @Nullable String value = request.guardianCookies().get(name);
        if (value == null || value.isEmpty()) {
            return FoundRun.nothingSent("the request has no cookie of this flow" + crossSiteHint(values));
        }
        if (name.length() + value.length() > MAX_SIZE) {
            return FoundRun.none("its cookie is too long");
        }
        try {
            FoundRun found = seal.open(flowId, value);
            Run run = found.run();
            return run != null && run.isExpired(now) ? FoundRun.none("its run has expired") : found;
        } catch (UnreadableRunException exception) {
            return FoundRun.none("its cookie " + exception.getMessage());
        }
    }

    // Browsers leave out the cookie when a payment page sends the user back with a POST.
    private static String crossSiteHint(Map<String, ?> request) {
        Object origin = request.get("headers") instanceof Map<?, ?> headers ? headers.get("sec-fetch-site") : null;
        return "cross-site".equals(origin) && "POST".equals(request.get("method"))
                ? ". Another site sent this POST, and browsers leave out the cookie then. Answer it with a redirect"
                        + " (303) to a GET request, and make that one the stage, or let the stage find its run with a lookup"
                : "";
    }

    /** Characters of the cookie that this run needs. */
    public int sizeOf(long flowId, Run run) {
        return settings.nameFor(flowId).length() + seal.sizeOf(flowId, run);
    }

    public CookieChange set(long flowId, Run run, Instant now) {
        return new CookieChange(settings.nameFor(flowId), seal.seal(flowId, run), maxAge(now, run.endsAt()));
    }

    /** Only refers to a run that the store keeps. */
    public CookieChange refer(long flowId, RunReference reference, Instant now, Instant endsAt) {
        return new CookieChange(settings.nameFor(flowId), seal.seal(flowId, reference), maxAge(now, endsAt));
    }

    private static Duration maxAge(Instant now, Instant endsAt) {
        // The browser counts in seconds.
        return Duration.ofSeconds(Duration.between(now, endsAt).toSeconds() + 1);
    }

    public CookieChange remove(long flowId) {
        return CookieChange.remove(settings.nameFor(flowId));
    }

    /** Makes sure that the headers of the next request do not get too long. */
    public List<CookieChange> fit(RequestCookies request, List<CookieChange> changes, LimitedLog log) {
        return CookieBudget.fit(settings, request, changes, log);
    }
}

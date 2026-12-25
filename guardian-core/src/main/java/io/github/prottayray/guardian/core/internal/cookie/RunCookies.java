package io.github.prottayray.guardian.core.internal.cookie;

import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Keeps runs in encrypted cookies, one for each flow. */
public final class RunCookies {

    /** Longest name and value of one cookie. Browsers accept 4,096 characters with the attributes. */
    public static final int MAX_SIZE = 3_800;

    private final CookieSettings settings;
    private final CookieCipher cipher;
    private final RunCodec codec;

    public RunCookies(CookieSettings settings, KeyRing keyRing, KeyScope scope) {
        this.settings = settings;
        this.cipher = new CookieCipher(keyRing, scope);
        this.codec = new RunCodec(scope);
    }

    /** Finds the run of a flow. The problem that it returns is only for the log. */
    public FoundRun find(RequestCookies request, long flowId, Instant now) {
        String name = settings.nameFor(flowId);
        @Nullable String value = request.guardianCookies().get(name);
        if (value == null || value.isEmpty()) {
            return FoundRun.none("the request has no cookie of this flow");
        }
        if (name.length() + value.length() > MAX_SIZE) {
            return FoundRun.none("its cookie is too long");
        }
        try {
            Run run = codec.read(flowId, cipher.decrypt(value));
            return run.isExpired(now) ? FoundRun.none("its run has expired") : FoundRun.of(run);
        } catch (UnreadableCookieException exception) {
            return FoundRun.none("its cookie " + exception.getMessage());
        }
    }

    /** Characters of the cookie that this run needs. */
    public int sizeOf(long flowId, Run run) {
        return settings.nameFor(flowId).length() + cipher.lengthFor(codec.write(flowId, run).length);
    }

    public CookieChange set(long flowId, Run run, Instant now) {
        // The browser counts in seconds.
        Duration maxAge = Duration.ofSeconds(Duration.between(now, run.endsAt()).toSeconds() + 1);
        return new CookieChange(settings.nameFor(flowId), cipher.encrypt(codec.write(flowId, run)), maxAge);
    }

    public CookieChange remove(long flowId) {
        return CookieChange.remove(settings.nameFor(flowId));
    }

    /** Makes sure that the headers of the next request do not get too long. */
    public List<CookieChange> fit(RequestCookies request, List<CookieChange> changes) {
        return CookieBudget.fit(settings, request, changes);
    }
}

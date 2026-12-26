package io.github.prottayray.guardian.core.internal.run;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One way of a user through a flow, after its last successful stage. It never changes: a stage that succeeds
 * creates the next one.
 *
 * @param stageId the last successful stage
 * @param stageCount how often this stage succeeded in this visit
 * @param visit how often the run moved from the cookie to Redis
 * @param deviated whether the run came here in a way that {@code ENFORCE} would not have allowed, or that nobody
 *     checked. It stays so until the run ends
 * @param startedAt when the first stage succeeded
 * @param lastTransitionAt when the last stage succeeded
 * @param expiresAt until when the next stage has to succeed
 * @param cookieStayEndsAt when the run has to leave the cookie. No stage moves this time. Null for a run in Redis
 * @param owner the user to whom the run belongs, null when it belongs to nobody
 * @param context values of the application
 */
public record Run(
        String id,
        long flowVersionId,
        long stageId,
        long stageCount,
        long visit,
        boolean deviated,
        Instant startedAt,
        Instant lastTransitionAt,
        Instant expiresAt,
        @Nullable Instant cookieStayEndsAt,
        @Nullable Owner owner,
        Map<String, Object> context) {

    /** Clocks of instances can differ a little. The user gets the benefit of the doubt. */
    public static final Duration CLOCK_TOLERANCE = Duration.ofSeconds(5);

    /** After this time a run ends, whatever its stages say. So versions that were replaced long ago can go away. */
    static final Duration LONGEST = Duration.ofDays(30);

    private static final int ID_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Creates an ID that nobody can guess. */
    public static String newId() {
        byte[] id = new byte[ID_BYTES];
        RANDOM.nextBytes(id);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(id);
    }

    /** Whether the run is kept in Redis. Otherwise the cookie contains it. */
    public boolean isInRedis() {
        return cookieStayEndsAt == null;
    }

    /** The time from which on this run is worthless. */
    public Instant endsAt() {
        return cookieStayEndsAt == null || expiresAt.isBefore(cookieStayEndsAt) ? expiresAt : cookieStayEndsAt;
    }

    public boolean isExpired(Instant now) {
        return now.isAfter(endsAt().plus(CLOCK_TOLERANCE));
    }

    /** Without the context, so that no private value gets into a log. */
    @Override
    public String toString() {
        return "Run[" + id + "]";
    }
}

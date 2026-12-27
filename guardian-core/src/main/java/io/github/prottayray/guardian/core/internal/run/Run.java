package io.github.prottayray.guardian.core.internal.run;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One way of a user through a flow, after its last successful stage. It never changes: a stage that succeeds
 * creates the next one.
 *
 * @param stageKey the last successful stage
 * @param stageCount how often this stage succeeded in this visit
 * @param visit how often the run moved from the client to the store
 * @param deviated whether the run came here in a way that {@code ENFORCE} would not have allowed, or that nobody
 *     checked. It stays so until the run ends
 * @param startedAt when the first stage succeeded
 * @param lastTransitionAt when the last stage succeeded
 * @param expiresAt until when the next stage has to succeed
 * @param clientStayEndsAt when the run has to leave the client. No stage moves this time. Null for a run in the store
 * @param owner the user to whom the run belongs, null when it belongs to nobody
 * @param context values of the application
 */
public record Run(
        String id,
        UUID flowVersionId,
        String stageKey,
        long stageCount,
        long visit,
        boolean deviated,
        Instant startedAt,
        Instant lastTransitionAt,
        Instant expiresAt,
        @Nullable Instant clientStayEndsAt,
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

    /** Whether a store keeps the run. Otherwise the client does. */
    public boolean isServerSide() {
        return clientStayEndsAt == null;
    }

    /**
     * How much earlier or later than its limits the next stage can be. Only the clocks of instances differ. For a run in
     * the store, all times are from the store.
     */
    Duration timingTolerance() {
        return isServerSide() ? Duration.ZERO : CLOCK_TOLERANCE;
    }

    /** The time from which on this run is worthless. */
    public Instant endsAt() {
        return clientStayEndsAt == null || expiresAt.isBefore(clientStayEndsAt) ? expiresAt : clientStayEndsAt;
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

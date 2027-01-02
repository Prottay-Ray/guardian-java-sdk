package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.spring.BlockedReason;

final class BlockedReasons {

    private BlockedReasons() {}

    static BlockedReason of(Verdict verdict) {
        return switch (verdict) {
            case RUN_NOT_FOUND, LOOKUP_REFUSED -> BlockedReason.FLOW_RUN_NOT_FOUND;
            case RUN_OUTDATED -> BlockedReason.FLOW_RUN_OUTDATED;
            case BUSY -> BlockedReason.FLOW_RUN_BUSY;
            case BODY_TOO_LARGE -> BlockedReason.FLOW_BODY_TOO_LARGE;
            case UNAVAILABLE -> BlockedReason.FLOW_UNAVAILABLE;
            case VIOLATION, ALLOWED -> BlockedReason.FLOW_VIOLATION;
        };
    }
}

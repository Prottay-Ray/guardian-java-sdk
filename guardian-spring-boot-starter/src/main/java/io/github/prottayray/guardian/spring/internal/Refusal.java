package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.spring.FlowRefusal;
import io.github.prottayray.guardian.spring.RefusalReason;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What a listener receives. */
record Refusal(
        long flowId, String flowName, @Nullable String stageName, RefusalReason reason, boolean blocked, Instant time)
        implements FlowRefusal {}

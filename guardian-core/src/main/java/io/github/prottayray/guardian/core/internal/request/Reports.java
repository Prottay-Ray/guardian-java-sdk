package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;

/** Where a request says what happens to it. */
record Reports(DecisionListener listener, LimitedLog log) {}

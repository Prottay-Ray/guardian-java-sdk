package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;

record Reports(DecisionListener listener, LimitedLog log) {}

package io.github.prottayray.guardian.core.internal.run;

// When it is not the version of a run, it is the one for new runs, because the request has no run that it can continue.
record DecidingVersion(long number, boolean isOfRun) {}

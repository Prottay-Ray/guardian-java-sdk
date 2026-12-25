package io.github.prottayray.guardian.core.internal.run;

/** Finds the run of a request, for example in its cookie. */
@FunctionalInterface
public interface RunSource {

    FoundRun find(long flowId);
}

package io.github.prottayray.guardian.core.internal.run;

/** Finds the run that the client sent, or the reference to it. Only the implementation knows how a client keeps it. */
@FunctionalInterface
public interface RunSource {

    FoundRun find(long flowId);
}

package io.github.prottayray.guardian.core.internal.run;

// Only the implementation knows how a client keeps its run.
@FunctionalInterface
public interface RunSource {

    FoundRun find(long flowId);
}

package io.github.prottayray.guardian.core.internal.run;

/** What the client keeps while its run is in the store. It never changes, so it also fits after a webhook moved the run. */
public record RunReference(String runId, long flowVersionId) {

    /** Without the ID, which would let nobody in, but does not belong in a log either. */
    @Override
    public String toString() {
        return "RunReference[version " + flowVersionId + "]";
    }
}

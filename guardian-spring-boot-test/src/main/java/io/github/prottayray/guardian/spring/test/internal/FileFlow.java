package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.ResolutionPolicy;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A flow as its file describes it. */
record FileFlow(
        String name,
        long version,
        boolean contextPropagationEnabled,
        boolean sharesRequests,
        List<FileStage> stages,
        List<FileConnector> connectors) {

    /** Whether a connector leads from this stage to another one. */
    boolean hasNext(FileStage stage) {
        return connectors.stream().anyMatch(connector -> connector.from().equals(stage.key()));
    }

    /** Whether a connector leads to this stage. */
    boolean hasPrevious(FileStage stage) {
        return connectors.stream().anyMatch(connector -> connector.to().equals(stage.key()));
    }

    boolean repeats(FileStage stage) {
        return connectors.contains(new FileConnector(stage.key(), stage.key()));
    }

    List<String> services() {
        return stages.stream().map(FileStage::service).distinct().toList();
    }

    /** Connects two stages by their keys. */
    record FileConnector(String from, String to) {}

    /** One request. Storage, TTL and whitelist are null on a last stage. */
    record FileStage(
            String key,
            String name,
            String service,
            @Nullable StoragePolicy storagePolicy,
            @Nullable Long ttlMs,
            @Nullable List<String> contextWhitelist,
            FileIdentifier identifier,
            FileValidator validator) {}

    /** Which requests are the stage, and how to find their run. */
    record FileIdentifier(
            String requestMatcher,
            ResolutionPolicy resolutionPolicy,
            @Nullable String lookupParams,
            @Nullable String indexParams) {}

    /** What has to be true for the stage. */
    record FileValidator(
            long delayMinMs,
            @Nullable Long delayMaxMs,
            long repeatMin,
            @Nullable Long repeatMax,
            @Nullable String requestValidator,
            @Nullable String responseValidator) {

        /** For a stage without a validator. */
        static final FileValidator DEFAULT = new FileValidator(0, null, 1, 1L, null, null);

        boolean allowsRepetition() {
            return repeatMax == null || repeatMax > 1;
        }
    }
}

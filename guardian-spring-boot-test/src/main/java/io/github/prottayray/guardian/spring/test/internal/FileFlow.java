package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.ResolutionPolicy;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import java.util.List;
import org.jspecify.annotations.Nullable;

record FileFlow(
        String name,
        long version,
        boolean contextPropagationEnabled,
        boolean sharesRequests,
        List<FileStage> stages,
        List<FileConnector> connectors) {

    boolean hasNext(FileStage stage) {
        return connectors.stream().anyMatch(connector -> connector.from().equals(stage.key()));
    }

    boolean hasPrevious(FileStage stage) {
        return connectors.stream().anyMatch(connector -> connector.to().equals(stage.key()));
    }

    boolean repeats(FileStage stage) {
        return connectors.contains(new FileConnector(stage.key(), stage.key()));
    }

    List<String> services() {
        return stages.stream().map(FileStage::service).distinct().toList();
    }

    record FileConnector(String from, String to) {}

    // Storage, TTL and whitelist are null on a last stage.
    record FileStage(
            String key,
            String name,
            String service,
            @Nullable StoragePolicy storagePolicy,
            @Nullable Long ttlMs,
            @Nullable List<String> contextWhitelist,
            FileIdentifier identifier,
            FileValidator validator) {}

    record FileIdentifier(
            String requestMatcher,
            ResolutionPolicy resolutionPolicy,
            @Nullable String lookupParams,
            @Nullable String indexParams) {}

    record FileValidator(
            long delayMinMs,
            @Nullable Long delayMaxMs,
            long repeatMin,
            @Nullable Long repeatMax,
            @Nullable String requestValidator,
            @Nullable String responseValidator) {

        // For a stage without a validator.
        static final FileValidator DEFAULT = new FileValidator(0, null, 1, 1L, null, null);

        boolean allowsRepetition() {
            return repeatMax == null || repeatMax > 1;
        }
    }
}

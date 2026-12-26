package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileStage;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileValidator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Writes a flow in the form in which guardian-server delivers versions. */
final class DeliveredVersion {

    private DeliveredVersion() {}

    static Map<String, Object> of(UUID id, FileFlow flow) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("flowVersionId", id.toString());
        json.put("version", flow.version());
        json.put("requires", List.of());
        json.put("contextPropagationEnabled", flow.contextPropagationEnabled());
        json.put("sharesRequests", flow.sharesRequests());
        json.put("stages", flow.stages().stream().map(DeliveredVersion::write).toList());
        json.put(
                "connectors",
                flow.connectors().stream()
                        .map(connector -> Map.of(
                                "fromStageKey", connector.from(),
                                "toStageKey", connector.to()))
                        .toList());
        return json;
    }

    private static Map<String, Object> write(FileStage stage) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("stageKey", stage.key());
        json.put("serviceName", stage.service());
        json.put("name", stage.name());
        json.put(
                "storagePolicy",
                stage.storagePolicy() == null ? null : stage.storagePolicy().name());
        json.put("ttlMs", stage.ttlMs());
        json.put("contextWhitelist", stage.contextWhitelist());
        Map<String, Object> identifier = new LinkedHashMap<>();
        identifier.put("requestMatcher", stage.identifier().requestMatcher());
        identifier.put("resolutionPolicy", stage.identifier().resolutionPolicy().name());
        identifier.put("lookupParams", stage.identifier().lookupParams());
        identifier.put("indexParams", stage.identifier().indexParams());
        json.put("identifier", identifier);
        json.put("validator", write(stage.validator()));
        return json;
    }

    private static Map<String, Object> write(FileValidator validator) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("delayMinMs", validator.delayMinMs());
        json.put("delayMaxMs", validator.delayMaxMs());
        json.put("repeatMin", validator.repeatMin());
        json.put("repeatMax", validator.repeatMax());
        json.put("requestValidator", validator.requestValidator());
        json.put("responseValidator", validator.responseValidator());
        return json;
    }
}

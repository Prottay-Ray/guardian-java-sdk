package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileStage;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileValidator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes a flow in the form in which guardian-server delivers versions. There, stages have numbers. */
final class DeliveredVersion {

    private final List<String> keys;

    private DeliveredVersion(FileFlow flow) {
        this.keys = flow.stages().stream().map(FileStage::key).toList();
    }

    static Map<String, Object> of(long id, FileFlow flow) {
        DeliveredVersion version = new DeliveredVersion(flow);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("flowVersionId", id);
        json.put("flowId", id);
        json.put("version", flow.version());
        json.put("contextPropagationEnabled", flow.contextPropagationEnabled());
        json.put("stages", flow.stages().stream().map(version::write).toList());
        json.put(
                "connectors",
                flow.connectors().stream()
                        .map(connector -> Map.of(
                                "fromStageId", version.idOf(connector.from()),
                                "toStageId", version.idOf(connector.to())))
                        .toList());
        return json;
    }

    private long idOf(String key) {
        return keys.indexOf(key) + 1L;
    }

    private Map<String, Object> write(FileStage stage) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", idOf(stage.key()));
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

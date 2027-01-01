package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

final class ExampleFlows {

    private final Map<String, Object> content;

    ExampleFlows() {
        try {
            content = map(JsonReader.read(Files.readAllBytes(Path.of(System.getProperty("guardian.flowExamples")))));
        } catch (IOException | JsonException exception) {
            throw new IllegalStateException(exception);
        }
    }

    List<Map<String, Object>> cases() {
        return list(content.get("cases"));
    }

    // The number of a case, starting at 1, is the ID of its flow.
    List<String> write(Path directory) {
        return IntStream.rangeClosed(1, cases().size())
                .mapToObj(number -> {
                    try {
                        Path file = directory.resolve(number + ".json");
                        Files.write(file, JsonWriter.write(toFile(number)));
                        return file.toUri().toString();
                    } catch (IOException exception) {
                        throw new IllegalStateException(exception);
                    }
                })
                .toList();
    }

    static String nameOf(int number) {
        return "Case " + number;
    }

    private Map<String, Object> toFile(int number) {
        Map<String, Object> flow = map(cases().get(number - 1).get("flow"));
        List<Object> connectors = new ArrayList<>();
        List<Object> notLast = new ArrayList<>();
        for (Map<String, Object> connector : list(flow.get("connectors"))) {
            connectors.add(Map.of("fromStageKey", connector.get("from"), "toStageKey", connector.get("to")));
            notLast.add(connector.get("from"));
        }
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("formatVersion", 1L);
        file.put("name", nameOf(number));
        file.putAll(withDefaults("flow", flow));
        file.put("connectors", connectors);
        file.put(
                "stages",
                list(flow.get("stages")).stream()
                        .map(stage -> toStage(withDefaults("stage", stage), notLast.contains(stage.get("stageKey"))))
                        .toList());
        return file;
    }

    private static Map<String, Object> toStage(Map<String, Object> flat, boolean hasNext) {
        Map<String, Object> stage = new LinkedHashMap<>(flat);
        stage.put("name", flat.get("stageKey"));
        stage.put("identifier", take(stage, "requestMatcher", "resolutionPolicy", "lookupParams", "indexParams"));
        stage.put(
                "validator",
                take(
                        stage,
                        "delayMinMs",
                        "delayMaxMs",
                        "repeatMin",
                        "repeatMax",
                        "requestValidator",
                        "responseValidator"));
        if (!hasNext) {
            take(stage, "storagePolicy", "ttlMs", "contextKeys");
        }
        return stage;
    }

    private static Map<String, Object> take(Map<String, Object> from, String... names) {
        Map<String, Object> taken = new LinkedHashMap<>();
        for (String name : names) {
            taken.put(name, from.remove(name));
        }
        return taken;
    }

    Map<String, Object> withDefaults(String kind, Object value) {
        Map<String, Object> merged =
                new LinkedHashMap<>(map(map(content.get("defaults")).get(kind)));
        merged.putAll(map(value));
        return merged;
    }

    // JSON has only texts as names.
    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    // The same. A file with something else in the list is wrong, and its test fails.
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }
}

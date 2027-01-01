package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

// flow-examples.json explains itself.
final class ExampleFile {

    private final Map<String, Object> content;

    ExampleFile() {
        try (InputStream file = getClass().getResourceAsStream("/flow-examples.json")) {
            content = map(JsonReader.read(file.readAllBytes()));
        } catch (IOException | JsonException exception) {
            throw new IllegalStateException(exception);
        }
    }

    List<Map<String, Object>> requests() {
        return list(content.get("requests"));
    }

    List<Map<String, Object>> cases() {
        return list(content.get("cases"));
    }

    // The number of a case, starting at 1, is the ID of its flow.
    List<SampleFlow> flows() {
        return IntStream.rangeClosed(1, cases().size())
                .mapToObj(id -> toFlow(id, map(cases().get(id - 1).get("flow"))))
                .toList();
    }

    private SampleFlow toFlow(long id, Map<String, Object> flow) {
        FlowBuilder builder = FlowBuilder.flow(id);
        if (Boolean.FALSE.equals(withDefaults("flow", flow).get("contextPropagationEnabled"))) {
            builder.withoutContext();
        }
        List<String> names = list(flow.get("stages")).stream()
                .map(stage -> (String) stage.get("stageKey"))
                .toList();
        for (Map<String, Object> stage : list(flow.get("stages"))) {
            builder.separateStage((String) stage.get("stageKey"), settings(withDefaults("stage", stage)));
        }
        for (Map<String, Object> connector : list(flow.get("connectors"))) {
            builder.connect(names.indexOf(connector.get("from")) + 1, names.indexOf(connector.get("to")) + 1);
        }
        return builder.build();
    }

    // Names and values in turns, as FlowBuilder takes them.
    private static String[] settings(Map<String, Object> stage) {
        Map<String, Object> settings = new LinkedHashMap<>(stage);
        settings.put("serviceName", settings.remove("service"));
        return settings.entrySet().stream()
                .filter(setting -> setting.getValue() != null || "repeatMax".equals(setting.getKey()))
                .flatMap(setting -> List.of(setting.getKey(), toText(setting.getValue())).stream())
                .toArray(String[]::new);
    }

    private static String toText(Object value) {
        return value instanceof String text ? text : new String(JsonWriter.write(value), StandardCharsets.UTF_8);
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

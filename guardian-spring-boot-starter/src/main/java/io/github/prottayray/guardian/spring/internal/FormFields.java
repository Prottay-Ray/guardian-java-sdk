package io.github.prottayray.guardian.spring.internal;

import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Reads the fields of a form as a server does, but without using up the body. */
final class FormFields {

    private static final String[] NONE = {};

    private FormFields() {}

    /** Adds the fields of a form to the parameters of the address, which come first. */
    static Map<String, String[]> addTo(
            Map<String, String[]> parameters, @Nullable String query, String form, Charset charset) {
        Map<String, List<String>> fields = read(form, charset);
        if (hasFields(parameters, read(query == null ? "" : query, charset), fields)) {
            return parameters;
        }
        Map<String, String[]> all = new LinkedHashMap<>(parameters);
        fields.forEach((name, values) -> {
            List<String> joined = new ArrayList<>(List.of(all.getOrDefault(name, NONE)));
            joined.addAll(values);
            all.put(name, joined.toArray(String[]::new));
        });
        return Collections.unmodifiableMap(all);
    }

    /** The requests of MockMvc have a body and the fields in it at the same time. */
    private static boolean hasFields(
            Map<String, String[]> parameters, Map<String, List<String>> query, Map<String, List<String>> fields) {
        return fields.keySet().stream()
                .anyMatch(name -> parameters.getOrDefault(name, NONE).length
                        > query.getOrDefault(name, List.of()).size());
    }

    private static Map<String, List<String>> read(String text, Charset charset) {
        Map<String, List<String>> fields = new LinkedHashMap<>();
        for (String field : text.split("&")) {
            String[] parts = field.split("=", 2);
            try {
                String name = URLDecoder.decode(parts[0], charset);
                String value = parts.length == 1 ? "" : URLDecoder.decode(parts[1], charset);
                if (!name.isEmpty()) {
                    add(fields, name, value);
                }
            } catch (IllegalArgumentException exception) {
                // Servers leave out a field that is not encoded correctly.
                continue;
            }
        }
        return fields;
    }

    private static void add(Map<String, List<String>> fields, String name, String value) {
        fields.computeIfAbsent(name, missing -> new ArrayList<>()).add(value);
    }
}

package io.github.prottayray.guardian.spring.boot;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.util.StringUtils;

/** Collects everything that is wrong with the properties, so that one start shows all of it. */
final class PropertyChecker {

    // guardian-server accepts only these characters in its headers.
    private static final Pattern HEADER_VALUE = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    private final List<String> problems = new ArrayList<>();

    /** Reports a problem of a property. The text continues the name of the property. */
    void report(String name, String problem) {
        problems.add("- " + name + " " + problem);
    }

    void requireNoProblems() {
        if (!problems.isEmpty()) {
            throw new InvalidPropertiesException(problems);
        }
    }

    /** Returns the value, or reports that it is missing. */
    @Nullable String required(String name, @Nullable String value, String advice) {
        if (!StringUtils.hasText(value)) {
            report(name, "is missing. " + advice);
            return null;
        }
        return value.trim();
    }

    /** Returns the value, or reports that guardian-server would not accept it. Null and blank are the same. */
    @Nullable String identifier(String name, @Nullable String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String identifier = value.trim();
        if (!HEADER_VALUE.matcher(identifier).matches()) {
            report(
                    name,
                    "has the value \"" + identifier + "\". It can have at most 128 characters, and only letters,"
                            + " digits and . _ : -");
        }
        return identifier;
    }
}

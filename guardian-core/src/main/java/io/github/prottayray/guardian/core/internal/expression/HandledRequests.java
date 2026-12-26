package io.github.prottayray.guardian.core.internal.expression;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The requests that one handler of the application answers. In doubt, it says that a request fits.
 *
 * @param methods in upper case, empty for all
 * @param segments the parts of the path, with an empty text for a part that can be anything
 * @param isOpen whether more parts can follow
 */
public record HandledRequests(Set<String> methods, List<String> segments, boolean isOpen) {

    static final String ANYTHING = "";
    private static final Set<String> METHODS_THAT_ALWAYS_FIT = Set.of("HEAD", "OPTIONS", "TRACE");
    // With one level of braces inside, as in {id:[0-9]{3}}.
    private static final Pattern VARIABLE = Pattern.compile("\\{(\\*?)(?:[^{}]|\\{[^{}]*})*}");

    public HandledRequests {
        methods = Set.copyOf(methods);
        segments = List.copyOf(segments);
    }

    /**
     * Reads a pattern of Spring or of a servlet, such as <code>/trips/{id}/payment</code> or {@code /files/**}.
     *
     * @param methods in upper case, empty for all
     */
    public static HandledRequests of(String pattern, Set<String> methods) {
        String simple = VARIABLE.matcher(pattern).replaceAll(variable -> "*" + variable.group(1));
        List<String> segments = new ArrayList<>();
        for (String segment : split(simple)) {
            if (segment.contains("**")) {
                return new HandledRequests(methods, segments, true);
            }
            segments.add(segment.matches("[^*?{}%;$]+") ? segment : ANYTHING);
        }
        return new HandledRequests(methods, segments, false);
    }

    /** The same below another path. */
    public HandledRequests below(List<String> path) {
        return new HandledRequests(
                methods, Stream.concat(path.stream(), segments.stream()).toList(), isOpen);
    }

    /** The parts of a path, without empty ones. */
    public static List<String> split(String path) {
        return Arrays.stream(path.split("/")).filter(part -> !part.isEmpty()).toList();
    }

    boolean fitsMethod(String method) {
        return methods.isEmpty() || METHODS_THAT_ALWAYS_FIT.contains(method) || methods.contains(method);
    }

    boolean fitsPath(List<String> path) {
        return fitsCount(path.size()) && fitsBeginning(path);
    }

    boolean fitsCount(long count) {
        return isOpen ? count >= segments.size() : count == segments.size();
    }

    boolean fitsSegment(long index, String text) {
        return index < 0 || (index < segments.size() ? fits(segments.get((int) index), text) : isOpen);
    }

    /** Whether a path can begin with this text, which can end in the middle of a part. */
    boolean fitsStart(String start) {
        List<String> parts = split(start);
        if (parts.isEmpty()) {
            return true;
        }
        if (start.endsWith("/")) {
            return fitsBeginning(parts) && (isOpen || segments.size() > parts.size());
        }
        int last = parts.size() - 1;
        return fitsBeginning(parts.subList(0, last))
                && (last < segments.size() ? beginsWith(segments.get(last), parts.get(last)) : isOpen);
    }

    private boolean fitsBeginning(List<String> parts) {
        for (int index = 0; index < parts.size(); index++) {
            if (!fitsSegment(index, parts.get(index))) {
                return false;
            }
        }
        return true;
    }

    private static boolean beginsWith(String segment, String start) {
        return segment.isEmpty() || isUnusual(start) || segment.regionMatches(true, 0, start, 0, start.length());
    }

    private static boolean fits(String segment, String text) {
        return segment.isEmpty() || isUnusual(text) || segment.equalsIgnoreCase(text);
    }

    // Anything, or something that Spring can be told to read in another way, such as /payments.json.
    private static boolean isUnusual(String text) {
        return text.isEmpty() || text.contains(".") || text.contains("%");
    }
}

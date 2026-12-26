package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.ast.CelExpr;
import dev.cel.common.ast.CelExpr.ExprKind.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Says whether a request that a handler answers can fulfil a condition. It only says no when that is certain, and
 * everything that it does not understand is possible.
 */
@FunctionalInterface
interface HandlerCheck {

    HandlerCheck POSSIBLE = handler -> true;

    boolean fits(HandledRequests handler);

    static HandlerCheck of(CelExpr condition) {
        if (condition.getKind() != Kind.CALL) {
            return POSSIBLE;
        }
        CelExpr.CelCall call = condition.call();
        List<CelExpr> operands =
                Stream.concat(call.target().stream(), call.args().stream()).toList();
        return switch (call.function()) {
            case "_&&_" -> both(of(operands.get(0)), of(operands.get(1)));
            case "_||_" -> either(of(operands.get(0)), of(operands.get(1)));
            default -> comparison(call.function(), operands);
        };
    }

    private static HandlerCheck both(HandlerCheck left, HandlerCheck right) {
        return handler -> left.fits(handler) && right.fits(handler);
    }

    private static HandlerCheck either(HandlerCheck left, HandlerCheck right) {
        return handler -> left.fits(handler) || right.fits(handler);
    }

    private static HandlerCheck comparison(String function, List<CelExpr> operands) {
        return switch (function) {
            case "_==_" -> {
                boolean isConstantFirst = operands.get(0).getKind() == Kind.CONSTANT;
                yield equalTo(operands.get(isConstantFirst ? 1 : 0), operands.get(isConstantFirst ? 0 : 1));
            }
            case "@in" -> oneOf(operands.get(0), operands.get(1));
            case "startsWith" ->
                pathCheck(operands)
                        .<HandlerCheck>map(text -> handler -> handler.fitsStart(text))
                        .orElse(POSSIBLE);
            case "matches" ->
                pathCheck(operands)
                        .flatMap(PathPattern::segmentsOf)
                        .<HandlerCheck>map(segments -> handler -> handler.fitsPath(segments))
                        .orElse(POSSIBLE);
            default -> POSSIBLE;
        };
    }

    private static HandlerCheck oneOf(CelExpr value, CelExpr list) {
        if (list.getKind() != Kind.LIST) {
            return POSSIBLE;
        }
        List<HandlerCheck> checks = list.list().elements().stream()
                .map(element -> equalTo(value, element))
                .toList();
        return handler -> checks.stream().anyMatch(check -> check.fits(handler));
    }

    private static HandlerCheck equalTo(CelExpr value, CelExpr constant) {
        RequestPart part = RequestPart.of(value);
        Object expected = RequestPart.constantOf(constant);
        if (part == null) {
            return POSSIBLE;
        }
        if (expected instanceof Long count) {
            return part.kind() == RequestPart.Kind.SEGMENT_COUNT ? handler -> handler.fitsCount(count) : POSSIBLE;
        }
        if (!(expected instanceof String text)) {
            return POSSIBLE;
        }
        return switch (part.kind()) {
            case METHOD -> handler -> handler.fitsMethod(text);
            case PATH -> {
                List<String> segments = HandledRequests.split(text);
                yield handler -> handler.fitsPath(segments);
            }
            case SEGMENT -> handler -> handler.fitsSegment(part.index(), text);
            case SEGMENT_COUNT -> POSSIBLE;
        };
    }

    /** The text with which a function compares the path, if it does. */
    private static Optional<String> pathCheck(List<CelExpr> operands) {
        RequestPart part = RequestPart.of(operands.get(0));
        return part != null
                        && part.kind() == RequestPart.Kind.PATH
                        && RequestPart.constantOf(operands.get(1)) instanceof String text
                ? Optional.of(text)
                : Optional.empty();
    }

    /** The regular expressions that the console writes for a path such as <code>/trips/{}/payment</code>. */
    final class PathPattern {

        private static final String ANY_SEGMENT = "[^/]+";
        private static final Pattern ESCAPED = Pattern.compile("\\\\([.*+?^${}()|\\[\\]\\\\])");
        private static final Pattern NOT_PLAIN = Pattern.compile("[.*+?^${}()|\\[\\]\\\\]");

        private PathPattern() {}

        /** Empty for every other regular expression. */
        static Optional<List<String>> segmentsOf(String pattern) {
            if (!pattern.startsWith("^/") || !pattern.endsWith("$")) {
                return Optional.empty();
            }
            // A line break cannot be in a part, because Guardian shows it encoded or not at all.
            String[] parts = pattern.substring(2, pattern.length() - 1)
                    .replace(ANY_SEGMENT, "\n")
                    .split("/", -1);
            List<String> segments = new ArrayList<>();
            for (String part : parts) {
                boolean isAnything = part.contains("\n");
                if (part.isEmpty()
                        || !isAnything
                                && NOT_PLAIN
                                        .matcher(ESCAPED.matcher(part).replaceAll(""))
                                        .find()) {
                    return Optional.empty();
                }
                segments.add(
                        isAnything
                                ? HandledRequests.ANYTHING
                                : ESCAPED.matcher(part).replaceAll("$1"));
            }
            return Optional.of(segments);
        }
    }
}

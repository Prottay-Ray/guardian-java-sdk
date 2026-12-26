package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.CelAbstractSyntaxTree;
import dev.cel.common.CelSource;
import dev.cel.common.ast.CelConstant;
import dev.cel.common.ast.CelExpr;
import dev.cel.common.ast.CelExpr.ExprKind.Kind;
import dev.cel.parser.CelUnparserFactory;
import dev.cel.runtime.CelEvaluationListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The parts of a check that {@code &&} joins, so that the log can say which one failed. It shows the text of the
 * expression, never a value of a request.
 */
final class CheckParts {

    private static final int LONGEST_TEXT = 200;
    private static final String MIXED_TYPES =
            ". It compares a text with a number, which are never equal. string() makes a text of a number, as in"
                    + " string(context.tripId)";

    private final List<Part> parts;

    private CheckParts(List<Part> parts) {
        this.parts = List.copyOf(parts);
    }

    static CheckParts none() {
        return new CheckParts(List.of());
    }

    static CheckParts of(CelAbstractSyntaxTree tree) {
        List<Part> parts = new ArrayList<>();
        collect(tree.getExpr(), tree.getSource(), parts);
        return new CheckParts(parts);
    }

    private static void collect(CelExpr expression, CelSource source, List<Part> parts) {
        if (expression.getKind() == Kind.CALL && "_&&_".equals(expression.call().function())) {
            expression.call().args().forEach(side -> collect(side, source, parts));
        } else {
            parts.add(new Part(expression.id(), toText(expression, source), equalitiesIn(expression)));
        }
    }

    // A flow must stay usable when CEL cannot write down one of its expressions.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private static String toText(CelExpr expression, CelSource source) {
        try {
            return shorten(
                    CelUnparserFactory.newUnparser().unparse(CelAbstractSyntaxTree.newParsedAst(expression, source)));
        } catch (RuntimeException exception) {
            return "a part that cannot be shown";
        }
    }

    /** The comparisons that can be the reason why a part is false. */
    private static List<Equality> equalitiesIn(CelExpr expression) {
        if (expression.getKind() != Kind.CALL) {
            return List.of();
        }
        List<CelExpr> sides = expression.call().args();
        return switch (expression.call().function()) {
            case "_==_" -> List.of(new Equality(sides.get(0), sides.get(1)));
            case "_||_", "_&&_" ->
                sides.stream().flatMap(side -> equalitiesIn(side).stream()).toList();
            default -> List.of();
        };
    }

    /** Shortens the text of an expression to one line for the log. */
    static String shorten(String text) {
        String line = text.replaceAll("[\\s\\p{Cntrl}]+", " ");
        return line.length() <= LONGEST_TEXT ? line : line.substring(0, LONGEST_TEXT) + "...";
    }

    Answers newAnswers(WorkLimit.Counter counter) {
        return new Answers(counter);
    }

    private record Part(long id, String text, List<Equality> equalities) {}

    private record Equality(CelExpr left, CelExpr right) {}

    private enum Answer {
        FALSE,
        TEXT,
        NUMBER,
        OTHER;

        static Answer of(@Nullable Object value) {
            if (value instanceof Number) {
                return NUMBER;
            }
            if (value instanceof String) {
                return TEXT;
            }
            return Boolean.FALSE.equals(value) ? FALSE : OTHER;
        }

        static Answer of(CelConstant constant) {
            return switch (constant.getKind()) {
                case STRING_VALUE -> TEXT;
                case INT64_VALUE, UINT64_VALUE, DOUBLE_VALUE -> NUMBER;
                default -> OTHER;
            };
        }
    }

    /** What the parts were in one evaluation. Keeps no values. */
    final class Answers implements CelEvaluationListener {

        private final WorkLimit.Counter counter;
        private final Map<Long, Answer> known = new HashMap<>();

        private Answers(WorkLimit.Counter counter) {
            this.counter = counter;
            for (Part part : parts) {
                known.put(part.id(), null);
                for (Equality equality : part.equalities()) {
                    prepare(equality.left());
                    prepare(equality.right());
                }
            }
        }

        // CEL does not report constants.
        private void prepare(CelExpr side) {
            known.put(side.id(), side.getKind() == Kind.CONSTANT ? Answer.of(side.constant()) : null);
        }

        @Override
        public void callback(CelExpr expression, Object value) {
            counter.callback(expression, value);
            if (known.containsKey(expression.id())) {
                known.put(expression.id(), Answer.of(value));
            }
        }

        boolean isWorkExceeded() {
            return counter.isExceeded();
        }

        /** The first part that is false. */
        Optional<String> falsePart() {
            return parts.stream()
                    .filter(part -> known.get(part.id()) == Answer.FALSE)
                    .findFirst()
                    .map(part -> part.text()
                            + (part.equalities().stream().anyMatch(this::hasMixedTypes) ? MIXED_TYPES : ""));
        }

        /** The first part without an answer, because it had an error. */
        Optional<String> brokenPart() {
            return parts.stream()
                    .filter(part -> known.get(part.id()) == null)
                    .findFirst()
                    .map(Part::text);
        }

        private boolean hasMixedTypes(Equality equality) {
            Answer left = known.get(equality.left().id());
            Answer right = known.get(equality.right().id());
            return left == Answer.TEXT && right == Answer.NUMBER || left == Answer.NUMBER && right == Answer.TEXT;
        }
    }
}

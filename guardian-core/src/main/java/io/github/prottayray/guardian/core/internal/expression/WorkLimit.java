package io.github.prottayray.guardian.core.internal.expression;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import dev.cel.common.ast.CelConstant;
import dev.cel.common.ast.CelExpr;
import dev.cel.common.ast.CelExpr.CelCall;
import dev.cel.common.ast.CelExpr.CelComprehension;
import dev.cel.common.ast.CelExpr.ExprKind.Kind;
import dev.cel.runtime.CelEvaluationListener;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Ends an evaluation that is too expensive. Callers of the application choose the body, and an expression can read
 * it again and again.
 *
 * <p>It counts work and not time, so the same request always gets the same answer. Every value costs its size each
 * time an operation gets it. A text for a regular expression costs its length times the size of the pattern.
 */
final class WorkLimit {

    // Takes at most about 100 milliseconds on one core of a server. Decision 28 has the measurements.
    private static final long MAX_WORK = 7_000_000;
    // The same as in guardian-server. All patterns of an expression together can have this many steps.
    private static final long MAX_PATTERN_STEPS = 10_000;
    private static final String MATCHES = "matches";
    // How the macros map and filter add to their result. CEL does not copy the list each time.
    private static final Set<String> COLLECTING_FUNCTIONS = Set.of("_+_", "_?_:_");

    private final Map<Long, Integer> patternSizes = new HashMap<>();
    private final Set<Long> collectedLists = new HashSet<>();
    private long patternSteps;

    WorkLimit(CelExpr expression) throws ExpressionException {
        inspect(expression, Set.of());
    }

    Counter newCounter() {
        return new Counter();
    }

    private void inspect(CelExpr expression, Set<String> accumulators) throws ExpressionException {
        Set<String> known = accumulators;
        if (expression.getKind() == Kind.COMPREHENSION) {
            known = new HashSet<>(accumulators);
            known.add(expression.comprehension().accuVar());
        }
        if (expression.getKind() == Kind.CALL
                && MATCHES.equals(expression.call().function())) {
            inspectPattern(expression.call());
        }
        if (isCollecting(expression, known)) {
            collectedLists.add(expression.id());
        }
        for (CelExpr child : children(expression)) {
            inspect(child, known);
        }
    }

    private void inspectPattern(CelCall call) throws ExpressionException {
        List<CelExpr> operands = operands(call);
        CelExpr pattern = operands.get(1);
        if (pattern.getKind() != Kind.CONSTANT || pattern.constant().getKind() != CelConstant.Kind.STRING_VALUE) {
            throw new ExpressionException("The pattern of matches() must be a text in the expression itself, because"
                    + " a caller could send one that takes very long");
        }
        String text = pattern.constant().stringValue();
        patternSteps += PatternSize.estimate(text);
        // Compiling it could already need more memory than the application has.
        if (patternSteps > MAX_PATTERN_STEPS) {
            throw new ExpressionException("The patterns of matches() are too large. Repetitions such as {500} inside of"
                    + " each other multiply, and all patterns of an expression together can have " + MAX_PATTERN_STEPS
                    + " steps");
        }
        try {
            patternSizes.put(operands.get(0).id(), Pattern.compile(text).programSize());
        } catch (PatternSyntaxException exception) {
            throw new ExpressionException(exception.getMessage(), exception);
        }
    }

    private static boolean isCollecting(CelExpr expression, Set<String> accumulators) {
        return switch (expression.getKind()) {
            case IDENT -> accumulators.contains(expression.ident().name());
            case CALL ->
                COLLECTING_FUNCTIONS.contains(expression.call().function())
                        && expression.call().args().stream().anyMatch(child -> isCollecting(child, accumulators));
            default -> false;
        };
    }

    private static List<CelExpr> operands(CelCall call) {
        return Stream.concat(call.target().stream(), call.args().stream()).toList();
    }

    private static List<CelExpr> children(CelExpr expression) {
        return switch (expression.getKind()) {
            case SELECT -> List.of(expression.select().operand());
            case CALL -> operands(expression.call());
            case LIST -> expression.list().elements();
            case MAP ->
                expression.map().entries().stream()
                        .flatMap(entry -> Stream.of(entry.key(), entry.value()))
                        .toList();
            case COMPREHENSION -> children(expression.comprehension());
            default -> List.of();
        };
    }

    private static List<CelExpr> children(CelComprehension loop) {
        return List.of(loop.iterRange(), loop.accuInit(), loop.loopCondition(), loop.loopStep(), loop.result());
    }

    /** Counts the work of one evaluation. */
    final class Counter implements CelEvaluationListener {

        private long work;

        @Override
        public void callback(CelExpr expression, Object value) {
            work += collectedLists.contains(expression.id())
                    ? 1
                    : ValueView.weightOf(value) * patternSizes.getOrDefault(expression.id(), 1);
            if (isExceeded()) {
                throw new IllegalStateException("The expression needs too much work");
            }
        }

        /** CEL can ignore an exception on one side of {@code ||} or {@code &&}. */
        boolean isExceeded() {
            return work > MAX_WORK;
        }
    }
}

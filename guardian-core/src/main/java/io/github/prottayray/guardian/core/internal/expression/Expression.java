package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.CelAbstractSyntaxTree;
import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.CelRuntime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A compiled expression. Threads can share it. */
public final class Expression {

    private final String source;
    private final CelRuntime.Program program;
    private final WorkLimit workLimit;
    private final QuickCheck quickCheck;
    private final BodyUse bodyUse;
    private final CheckParts parts;
    private final HandlerCheck handlerCheck;

    private final MatchMemory matchMemory = new MatchMemory();

    Expression(
            CelAbstractSyntaxTree tree,
            String source,
            CelRuntime.Program program,
            WorkLimit workLimit,
            CheckParts parts) {
        this.source = source;
        this.program = program;
        this.workLimit = workLimit;
        this.quickCheck = QuickCheck.of(tree.getExpr());
        this.bodyUse = BodyUse.of(tree);
        this.parts = parts;
        this.handlerCheck = HandlerCheck.of(tree.getExpr());
    }

    /**
     * Whether the method or the path alone already make this condition false. Takes a small part of the time of
     * {@link #evaluate}, which would return false too.
     */
    public boolean isRuledOut(Map<?, ?> request) {
        return quickCheck.isFalse(request);
    }

    /** Whether a handler could answer a request for which this is true. Only false when that is certain. */
    public boolean canBeHandledBy(HandledRequests handler) {
        return handlerCheck.fits(handler);
    }

    /** Whether this was true for a request. */
    public MatchMemory matchMemory() {
        return matchMemory;
    }

    /** Reads what the expression needs of the body, for an evaluation after the application has read it. */
    public void readBodyNow(Map<?, ?> request) {
        // All other maps have their values already.
        if (request instanceof BodyUse.Source source) {
            bodyUse.readNow(source);
        }
    }

    /**
     * Evaluates the expression.
     *
     * @param variables a value for every variable of the {@link ExpressionKind}
     */
    public Object evaluate(Map<String, ?> variables) throws ExpressionException {
        return evaluate(variables, parts.newAnswers(workLimit.newCounter()));
    }

    /**
     * Evaluates a check.
     *
     * @return empty when it is true, otherwise the part of it that is not, for the log
     */
    public Optional<String> findFailedPart(Map<String, ?> variables) throws ExpressionException {
        CheckParts.Answers answers = parts.newAnswers(workLimit.newCounter());
        return Boolean.TRUE.equals(evaluate(variables, answers))
                ? Optional.empty()
                : Optional.of(answers.falsePart().orElse(source));
    }

    private Object evaluate(Map<String, ?> variables, CheckParts.Answers answers) throws ExpressionException {
        Map<String, Object> views = new HashMap<>();
        variables.forEach((name, value) -> views.put(name, ValueView.of(value)));
        try {
            Object result = program.trace(views, answers);
            requireWithinLimit(answers);
            return result;
        } catch (CelEvaluationException exception) {
            requireWithinLimit(answers);
            throw ExpressionException.of(exception, answers.brokenPart().orElseGet(() -> CheckParts.shorten(source)));
        }
    }

    /** Evaluates an expression that returns groups of values. */
    public Set<ValueGroup> evaluateGroups(Map<String, ?> variables) throws ExpressionException {
        return ValueGroup.read(evaluate(variables));
    }

    private static void requireWithinLimit(CheckParts.Answers answers) throws ExpressionException {
        if (answers.isWorkExceeded()) {
            throw new ExpressionException("The expression needs too much work for a value of this size");
        }
    }

    /** The text for the log, in one line and not too long. */
    public String shortText() {
        return CheckParts.shorten(source);
    }

    @Override
    public String toString() {
        return source;
    }
}

package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.ast.CelConstant;
import dev.cel.common.ast.CelExpr;
import dev.cel.common.ast.CelExpr.ExprKind.Kind;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Says for most requests without CEL that a condition is false. An application can have hundreds of matchers, and
 * almost every request fails all of them because of its method or path.
 *
 * <p>It only knows comparisons of {@code request.method} and {@code request.path} with a text, joined with
 * {@code &&} and {@code ||}. In CEL, {@code false && x} is false whatever x is, also when x fails. So the answer is
 * always the one of CEL.
 */
@FunctionalInterface
interface QuickCheck {

    QuickCheck UNKNOWN = request -> false;

    /** Whether the condition is false. When it is not, CEL has to say what it is. */
    boolean isFalse(Map<?, ?> request);

    static QuickCheck of(CelExpr condition) {
        if (condition.getKind() != Kind.CALL) {
            return UNKNOWN;
        }
        CelExpr.CelCall call = condition.call();
        List<CelExpr> operands =
                Stream.concat(call.target().stream(), call.args().stream()).toList();
        return switch (call.function()) {
            case "_&&_" -> anyFalse(of(operands.get(0)), of(operands.get(1)));
            case "_||_" -> bothFalse(of(operands.get(0)), of(operands.get(1)));
            case "_==_" -> {
                boolean isFieldFirst = operands.get(0).getKind() == Kind.SELECT;
                yield compare(operands.get(isFieldFirst ? 0 : 1), operands.get(isFieldFirst ? 1 : 0), String::equals);
            }
            case "startsWith" -> compare(operands.get(0), operands.get(1), String::startsWith);
            case "endsWith" -> compare(operands.get(0), operands.get(1), String::endsWith);
            default -> UNKNOWN;
        };
    }

    // CEL always gives two sides. Without streams, because every request runs hundreds of these checks, and their
    // garbage
    // was most of what a request cost.
    private static QuickCheck anyFalse(QuickCheck left, QuickCheck right) {
        return request -> left.isFalse(request) || right.isFalse(request);
    }

    private static QuickCheck bothFalse(QuickCheck left, QuickCheck right) {
        return request -> left.isFalse(request) && right.isFalse(request);
    }

    private static QuickCheck compare(CelExpr field, CelExpr text, BiPredicate<String, String> comparison) {
        String name = fieldOfRequest(field);
        if (name == null
                || text.getKind() != Kind.CONSTANT
                || text.constant().getKind() != CelConstant.Kind.STRING_VALUE) {
            return UNKNOWN;
        }
        String expected = Objects.requireNonNull(text.constant().stringValue());
        return request -> {
            try {
                return request.get(name) instanceof String value && !comparison.test(value, expected);
            } catch (UnreadableValueException exception) {
                // The path of a strange request. The matcher fails then, unless something else makes it false.
                return false;
            }
        };
    }

    /** Only fields that every request has. Reading them needs no work. */
    private static @Nullable String fieldOfRequest(CelExpr expression) {
        if (expression.getKind() != Kind.SELECT || expression.select().testOnly()) {
            return null;
        }
        CelExpr operand = expression.select().operand();
        String name = expression.select().field();
        boolean isKnown = operand.getKind() == Kind.IDENT
                && "request".equals(operand.ident().name())
                && ("method".equals(name) || "path".equals(name));
        return isKnown ? name : null;
    }
}

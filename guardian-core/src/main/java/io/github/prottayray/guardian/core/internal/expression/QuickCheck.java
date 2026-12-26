package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.ast.CelExpr;
import dev.cel.common.ast.CelExpr.ExprKind.Kind;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.stream.Stream;

/**
 * Says for most requests without CEL that a condition is false. An application can have hundreds of matchers, and
 * almost every request fails all of them because of its method or path.
 *
 * <p>It only knows comparisons of {@code request.method}, {@code request.path}, a part of {@code request.segments} and
 * their number with a constant, joined with {@code &&} and {@code ||}. In CEL, {@code false && x} is false whatever x is, also when x fails. So the answer is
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
                boolean isConstantFirst = operands.get(0).getKind() == Kind.CONSTANT;
                yield compare(
                        operands.get(isConstantFirst ? 1 : 0), operands.get(isConstantFirst ? 0 : 1), Object::equals);
            }
            case "startsWith" -> compare(operands.get(0), operands.get(1), textCheck(String::startsWith));
            case "endsWith" -> compare(operands.get(0), operands.get(1), textCheck(String::endsWith));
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

    private static BiPredicate<Object, Object> textCheck(BiPredicate<String, String> comparison) {
        return (value, expected) ->
                !(value instanceof String text && expected instanceof String part) || comparison.test(text, part);
    }

    private static QuickCheck compare(CelExpr value, CelExpr constant, BiPredicate<Object, Object> comparison) {
        RequestPart part = RequestPart.of(value);
        Object expected = RequestPart.constantOf(constant);
        if (part == null || expected == null) {
            return UNKNOWN;
        }
        return request -> {
            try {
                Object actual = part.read(request);
                return actual != null && actual.getClass() == expected.getClass() && !comparison.test(actual, expected);
            } catch (UnreadableValueException exception) {
                // The path of a strange request. The matcher fails then, unless something else makes it false.
                return false;
            }
        };
    }
}

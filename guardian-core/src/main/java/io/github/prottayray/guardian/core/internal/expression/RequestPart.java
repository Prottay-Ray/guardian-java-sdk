package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.ast.CelConstant;
import dev.cel.common.ast.CelExpr;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Something that every request has and that needs no work to read.
 *
 * @param index which segment, for {@link Kind#SEGMENT}
 */
record RequestPart(Kind kind, long index) {

    enum Kind {
        METHOD,
        PATH,
        SEGMENT,
        SEGMENT_COUNT
    }

    /** What an expression reads, or null when it is something else. */
    static @Nullable RequestPart of(CelExpr expression) {
        if (isField(expression, "method")) {
            return new RequestPart(Kind.METHOD, 0);
        }
        if (isField(expression, "path")) {
            return new RequestPart(Kind.PATH, 0);
        }
        if (expression.getKind() != CelExpr.ExprKind.Kind.CALL) {
            return null;
        }
        List<CelExpr> operands = Stream.concat(expression.call().target().stream(), expression.call().args().stream())
                .toList();
        if (operands.isEmpty() || !isField(operands.get(0), "segments")) {
            return null;
        }
        return switch (expression.call().function()) {
            case "size" -> new RequestPart(Kind.SEGMENT_COUNT, 0);
            case "_[_]" ->
                constantOf(operands.get(1)) instanceof Long index ? new RequestPart(Kind.SEGMENT, index) : null;
            default -> null;
        };
    }

    /** The text or the number, or null when this request does not have it, which is an error in CEL. */
    @Nullable Object read(Map<?, ?> request) {
        return switch (kind) {
            case METHOD -> request.get("method");
            case PATH -> request.get("path");
            case SEGMENT ->
                request.get("segments") instanceof List<?> segments && index >= 0 && index < segments.size()
                        ? segments.get((int) index)
                        : null;
            case SEGMENT_COUNT ->
                request.get("segments") instanceof List<?> segments ? Long.valueOf(segments.size()) : null;
        };
    }

    /** A constant text or whole number, or null. */
    static @Nullable Object constantOf(CelExpr expression) {
        if (expression.getKind() != CelExpr.ExprKind.Kind.CONSTANT) {
            return null;
        }
        CelConstant constant = expression.constant();
        return switch (constant.getKind()) {
            case STRING_VALUE -> constant.stringValue();
            case INT64_VALUE -> constant.int64Value();
            default -> null;
        };
    }

    private static boolean isField(CelExpr expression, String name) {
        return expression.getKind() == CelExpr.ExprKind.Kind.SELECT
                && !expression.select().testOnly()
                && name.equals(expression.select().field())
                && expression.select().operand().getKind() == CelExpr.ExprKind.Kind.IDENT
                && "request".equals(expression.select().operand().ident().name());
    }
}

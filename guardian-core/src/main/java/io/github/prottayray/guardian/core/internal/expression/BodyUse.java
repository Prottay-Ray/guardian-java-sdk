package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.CelAbstractSyntaxTree;
import dev.cel.common.ast.CelExpr;
import dev.cel.common.ast.CelExpr.CelIdent;
import dev.cel.common.ast.CelExpr.CelSelect;
import dev.cel.common.ast.CelExpr.ExprKind.Kind;
import dev.cel.common.ast.CelExprVisitor;
import java.util.HashSet;
import java.util.Set;

/**
 * The values of a request that an expression reads and that can come from its body.
 *
 * <p>A body can be read only once. Whoever needs it after the application has to read it before.
 */
record BodyUse(Set<String> names) {

    // The fields of a form are in the query too.
    private static final Set<String> FROM_BODY = Set.of("body", "query");

    static BodyUse of(CelAbstractSyntaxTree tree) {
        Set<String> names = new HashSet<>();
        new CelExprVisitor() {

            @Override
            protected void visit(CelExpr expression, CelSelect select) {
                if (isRequest(select.operand())) {
                    names.add(select.field());
                } else {
                    super.visit(expression, select);
                }
            }

            @Override
            protected void visit(CelExpr expression, CelIdent ident) {
                if (isRequest(expression)) {
                    // The whole request, for example in request["body"].
                    names.addAll(FROM_BODY);
                }
            }
        }.visit(tree);
        names.retainAll(FROM_BODY);
        return new BodyUse(Set.copyOf(names));
    }

    private static boolean isRequest(CelExpr expression) {
        return expression.getKind() == Kind.IDENT
                && "request".equals(expression.ident().name());
    }

    void readNow(Source request) {
        names.forEach(request::readForLater);
    }

    /** A request that still has its body. */
    @FunctionalInterface
    interface Source {

        /** Reads a value and keeps it. A problem only matters to an expression that needs the value. */
        void readForLater(String name);
    }
}

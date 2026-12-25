package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionCompiler;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.expression.ExpressionKind;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * Compiles each expression once. The versions of a flow mostly have the same ones, and a compiled expression needs much
 * more memory than its text.
 */
final class SharedExpressions {

    private final ExpressionCompiler compiler = new ExpressionCompiler();
    // Weak, so that an expression disappears together with the last version that has it.
    private final Map<Key, WeakReference<Expression>> known = new HashMap<>();

    Expression compile(ExpressionKind kind, String source) throws ExpressionException {
        Key key = new Key(kind, source);
        WeakReference<Expression> reference = known.get(key);
        Expression expression = reference == null ? null : reference.get();
        if (expression == null) {
            expression = compiler.compile(kind, source);
            known.put(key, new WeakReference<>(expression));
        }
        return expression;
    }

    /** Forgets the texts of expressions that no version has any more. */
    void removeUnused() {
        known.values().removeIf(reference -> reference.get() == null);
    }

    private record Key(ExpressionKind kind, String source) {}
}

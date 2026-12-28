package io.github.prottayray.guardian.core.internal.expression;

import java.util.Set;

public enum ExpressionKind {
    REQUEST_MATCHER(true, Variables.REQUEST),
    LOOKUP_PARAMS(false, Variables.REQUEST),
    INDEX_PARAMS(false, Variables.CONTEXT),
    REQUEST_VALIDATOR(true, Variables.REQUEST, Variables.CONTEXT),
    RESPONSE_VALIDATOR(true, Variables.REQUEST, Variables.RESPONSE, Variables.CONTEXT);

    private final boolean condition;
    private final Set<String> variables;

    ExpressionKind(boolean condition, String... variables) {
        this.condition = condition;
        this.variables = Set.of(variables);
    }

    boolean isCondition() {
        return condition;
    }

    boolean isCheck() {
        return this == REQUEST_VALIDATOR || this == RESPONSE_VALIDATOR;
    }

    Set<String> variables() {
        return variables;
    }

    private static final class Variables {

        private static final String REQUEST = "request";
        private static final String RESPONSE = "response";
        private static final String CONTEXT = "context";
    }
}

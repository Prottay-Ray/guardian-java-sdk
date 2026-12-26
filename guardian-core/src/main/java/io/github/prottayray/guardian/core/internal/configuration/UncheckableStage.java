package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;

/**
 * A stage of this service in a version that cannot be used. Guardian knows which requests it is, but not what they have
 * to fulfil.
 */
public record UncheckableStage(String key, String name, Expression requestMatcher) implements NamedStage {}

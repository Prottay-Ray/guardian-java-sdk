package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import org.jspecify.annotations.Nullable;

/** Says which request a stage is, and how the run of this request is found. */
public record StageIdentifier(
        Expression requestMatcher,
        ResolutionPolicy resolutionPolicy,
        @Nullable Expression lookupParams,
        @Nullable Expression indexParams) {}

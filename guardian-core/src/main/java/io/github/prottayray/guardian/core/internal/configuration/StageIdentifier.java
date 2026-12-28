package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import org.jspecify.annotations.Nullable;

// requestMatcher and lookupParams are null for a stage of another service, because only that one needs them.
public record StageIdentifier(
        @Nullable Expression requestMatcher,
        ResolutionPolicy resolutionPolicy,
        @Nullable Expression lookupParams,
        @Nullable Expression indexParams) {}

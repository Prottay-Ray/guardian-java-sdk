package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import org.jspecify.annotations.Nullable;

/**
 * Says which request a stage is, and how the run of this request is found.
 *
 * @param requestMatcher null for a stage of another service, because only that one needs it
 * @param lookupParams null for a stage of another service too
 */
public record StageIdentifier(
        @Nullable Expression requestMatcher,
        ResolutionPolicy resolutionPolicy,
        @Nullable Expression lookupParams,
        @Nullable Expression indexParams) {}

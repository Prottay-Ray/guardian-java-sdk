package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * The checks of a stage.
 *
 * @param delayMax null when there is no maximum
 * @param repeatMax null when there is no maximum
 */
public record StageValidator(
        Duration delayMin,
        @Nullable Duration delayMax,
        long repeatMin,
        @Nullable Long repeatMax,
        @Nullable Expression requestValidator,
        @Nullable Expression responseValidator) {}

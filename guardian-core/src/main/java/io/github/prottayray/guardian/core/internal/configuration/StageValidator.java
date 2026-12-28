package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

public record StageValidator(
        Duration delayMin,
        @Nullable Duration delayMax,
        long repeatMin,
        @Nullable Long repeatMax,
        @Nullable Expression requestValidator,
        @Nullable Expression responseValidator) {}

package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.Set;
import java.util.UUID;

/*
 * By which values a run in the store can be found.
 *
 * before: those of the stage before, which end
 * after: those from now on, empty for a run that is not in the store any more
 */
public record IndexChange(UUID flowVersionId, Set<ValueGroup> before, Set<ValueGroup> after) {}

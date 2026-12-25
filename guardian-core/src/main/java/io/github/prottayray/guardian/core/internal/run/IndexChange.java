package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import java.util.Set;

/**
 * By which values a run in Redis can be found.
 *
 * @param before those of the stage before, which end
 * @param after those from now on, empty for a run that is not in Redis any more
 */
public record IndexChange(long flowVersionId, Set<ValueGroup> before, Set<ValueGroup> after) {}

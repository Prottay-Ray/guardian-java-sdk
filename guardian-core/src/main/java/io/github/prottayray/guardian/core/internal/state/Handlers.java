package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.expression.HandledRequests;
import java.util.List;
import java.util.Optional;

/** Knows the handlers of the application. */
@FunctionalInterface
public interface Handlers {

    /** All requests that the application can answer, as it is now. Empty when not all of them are known. */
    Optional<List<HandledRequests>> find();
}

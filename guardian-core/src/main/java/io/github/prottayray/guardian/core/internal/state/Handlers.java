package io.github.prottayray.guardian.core.internal.state;

import io.github.prottayray.guardian.core.internal.expression.HandledRequests;
import java.util.List;
import java.util.Optional;

@FunctionalInterface
public interface Handlers {

    // As the application is now. Empty when not all of its handlers are known.
    Optional<List<HandledRequests>> find();
}

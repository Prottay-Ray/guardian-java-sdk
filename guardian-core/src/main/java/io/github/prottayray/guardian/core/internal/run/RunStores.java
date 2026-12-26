package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.key.KeyScope;

/** Creates the store for an environment and audience, which are only known when the configuration is loaded. */
@FunctionalInterface
public interface RunStores {

    RunStore forScope(KeyScope scope);
}

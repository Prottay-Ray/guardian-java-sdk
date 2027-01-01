package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.saved.SavedConfiguration;
import java.time.Instant;

// isOfThisCredential is false when another credential has got it, so that the environment is only likely.
record UsedBackup(String place, Instant savedAt, String environment, boolean isOfThisCredential) {

    static UsedBackup of(ConfigurationBackup.Copy copy) {
        SavedConfiguration saved = copy.saved();
        return new UsedBackup(copy.place(), saved.savedAt(), saved.environmentName(), saved.isOfThisCredential());
    }
}

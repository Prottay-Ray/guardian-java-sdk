package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;

/**
 * The saved configuration that an application started with.
 *
 * @param place where it is saved, for the log
 * @param environment name and ID of its environment
 * @param isOfThisCredential false when another credential has got it, so that the environment is only likely
 */
record UsedBackup(String place, Instant savedAt, String environment, boolean isOfThisCredential) {

    static UsedBackup of(ConfigurationBackup.Copy copy) {
        SavedConfiguration saved = copy.saved();
        return new UsedBackup(copy.place(), saved.savedAt(), saved.environmentName(), saved.isOfThisCredential());
    }
}

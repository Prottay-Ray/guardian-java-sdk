package io.github.prottayray.guardian.spring.boot;

import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * Why an application had no saved flows to start with, and how it gets some for the next time.
 *
 * @param file where the flows are saved, null when no file is configured
 * @param hasRedis whether they are saved in Redis too
 */
record MissingCopy(@Nullable Path file, boolean hasRedis) {

    static MissingCopy of(GuardianProperties properties) {
        Path file = properties.configuration().file();
        return new MissingCopy(
                file == null ? null : file.toAbsolutePath(), properties.redis().isConfigured());
    }

    /** What is wrong, as whole sentences. */
    String description() {
        if (file == null && !hasRedis) {
            return "There are no saved flows either, because this application saves them nowhere.";
        }
        StringBuilder text = new StringBuilder("There are no saved flows either.");
        if (file != null) {
            text.append(" guardian.configuration.file is ").append(file);
            text.append(
                    Files.exists(file)
                            ? ", but this file cannot be used. A warning in the log says why."
                            : ", but this file does not exist yet.");
        }
        if (hasRedis) {
            text.append(" The Redis of Guardian has none that can be used. If it cannot be read, the log says why.");
        }
        return text.toString();
    }

    /** What to do so that the next start does not need guardian-server. */
    String advice() {
        String saved = "Guardian saves the flows as soon as guardian-server has answered once, and the next start can"
                + " then do without it.";
        if (file == null && !hasRedis) {
            return "For the next time, give this application a copy of its flows: set guardian.configuration.file to a"
                    + " file that is still there after a restart, or connect a Redis with guardian.redis.host. "
                    + saved;
        }
        return file == null
                ? saved
                : saved + " Check that " + file + " is still there after a restart, for example on a volume.";
    }
}

package io.github.prottayray.guardian.core.internal.configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/** Saves the configuration in a file. */
public final class ConfigurationFile implements ConfigurationStore {

    private final Path path;
    private final ConfigurationFormat format;

    public ConfigurationFile(Path path, ConfigurationFormat format) {
        this.path = path.toAbsolutePath();
        this.format = format;
    }

    // Written next to the file and then renamed, so that a crash never leaves half of it.
    @Override
    public void save(SavedConfiguration configuration) throws IOException {
        String text = format.write(configuration);
        Path directory = Files.createDirectories(path.getParent());
        Path newFile = Files.createTempFile(directory, "guardian", ".tmp");
        try {
            Files.writeString(newFile, text);
            Files.move(newFile, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(newFile);
        }
    }

    @Override
    public Optional<SavedConfiguration> load() throws IOException {
        // Not readString, which would fail without a useful message when a byte is damaged.
        return Files.exists(path)
                ? Optional.of(format.read(new String(Files.readAllBytes(path), StandardCharsets.UTF_8)))
                : Optional.empty();
    }

    @Override
    public String toString() {
        return path.toString();
    }
}

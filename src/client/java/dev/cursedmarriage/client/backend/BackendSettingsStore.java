package dev.cursedmarriage.client.backend;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

public final class BackendSettingsStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("cursed_marriage");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path path;

    private BackendSettingsStore(Path path) {
        this.path = path;
    }

    public static BackendSettingsStore forPlayer(UUID playerUuid) {
        Path directory = FabricLoader.getInstance().getConfigDir().resolve("cursed-marriage");
        return new BackendSettingsStore(directory.resolve(playerUuid + "-backend.json"));
    }

    public BackendSettings load() {
        if (!Files.exists(path)) return new BackendSettings();
        try (Reader reader = Files.newBufferedReader(path)) {
            BackendSettings settings = GSON.fromJson(reader, BackendSettings.class);
            return settings == null ? new BackendSettings() : settings;
        } catch (Exception exception) {
            LOGGER.error("Could not read backend settings at {}", path, exception);
            return new BackendSettings();
        }
    }

    public synchronized void save(BackendSettings settings) {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(temporary)) {
                GSON.toJson(settings, writer);
            }
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            LOGGER.error("Could not save backend settings to {}", path, exception);
        }
    }
}

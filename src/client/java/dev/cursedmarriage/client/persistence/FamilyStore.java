package dev.cursedmarriage.client.persistence;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.cursedmarriage.model.FamilyData;
import dev.cursedmarriage.model.FamilyGraph;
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
import java.time.Instant;
import java.util.UUID;

public final class FamilyStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("cursed_marriage");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path path;

    private FamilyStore(Path path) {
        this.path = path;
    }

    public static FamilyStore forPlayer(UUID playerUuid) {
        Path directory = FabricLoader.getInstance().getConfigDir().resolve("cursed-marriage");
        return new FamilyStore(directory.resolve(playerUuid + ".json"));
    }

    public FamilyGraph load(UUID ownerUuid, String ownerName) {
        if (!Files.exists(path)) {
            return empty(ownerUuid, ownerName);
        }

        try (Reader reader = Files.newBufferedReader(path)) {
            FamilyData data = GSON.fromJson(reader, FamilyData.class);
            if (data == null || data.schemaVersion != 1 || data.ownerUuid == null
                || !ownerUuid.equals(data.ownerUuid)) {
                throw new IOException("Unsupported or mismatched family data");
            }
            data.ownerName = ownerName;
            FamilyGraph graph = new FamilyGraph(data);
            graph.recordPerson(ownerUuid, ownerName, System.currentTimeMillis());
            return graph;
        } catch (Exception exception) {
            Path backup = path.resolveSibling(path.getFileName() + ".broken-" + Instant.now().toEpochMilli());
            try {
                Files.copy(path, backup, StandardCopyOption.COPY_ATTRIBUTES);
                LOGGER.error("Could not read family data; copied it to {}", backup, exception);
            } catch (IOException backupException) {
                LOGGER.error("Could not read or back up family data at {}", path, exception);
                LOGGER.error("Family data backup also failed", backupException);
            }
            return empty(ownerUuid, ownerName);
        }
    }

    public synchronized void save(FamilyGraph graph) {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(temporary)) {
                GSON.toJson(graph.data(), writer);
            }
            try {
                Files.move(temporary, path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            LOGGER.error("Could not save family data to {}", path, exception);
        }
    }

    public Path path() {
        return path;
    }

    public synchronized Path exportData(Object exportData) throws IOException {
        Path directory = path.getParent().resolve("exports");
        Files.createDirectories(directory);
        String owner = path.getFileName().toString().replace(".json", "");
        Path exportPath = directory.resolve(owner + "-export-" + Instant.now().toEpochMilli() + ".json");
        try (Writer writer = Files.newBufferedWriter(exportPath)) {
            GSON.toJson(exportData, writer);
        }
        return exportPath;
    }

    private static FamilyGraph empty(UUID ownerUuid, String ownerName) {
        FamilyGraph graph = new FamilyGraph(new FamilyData(ownerUuid, ownerName));
        graph.recordPerson(ownerUuid, ownerName, System.currentTimeMillis());
        return graph;
    }
}

package com.fastasyncworldedit.neoforge;

import com.fastasyncworldedit.core.FAWEPlatformAdapterImpl;
import com.fastasyncworldedit.core.IFawe;
import com.fastasyncworldedit.core.queue.implementation.QueueHandler;
import com.fastasyncworldedit.core.queue.implementation.preloader.Preloader;
import com.fastasyncworldedit.core.regions.FaweMaskManager;
import com.fastasyncworldedit.core.util.TaskManager;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.GameProfileCache;

import java.io.File;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * FAWE platform implementation for NeoForge (server-only).
 */
public class FaweNeoForge implements IFawe {

    private final File directory;
    private final MinecraftServer server;
    private final NeoForgeTaskManager taskManager;

    public FaweNeoForge(Path directory, MinecraftServer server, NeoForgeTaskManager taskManager) {
        this.directory = directory.toFile();
        this.server = server;
        this.taskManager = taskManager;
    }

    @Override
    public File getDirectory() {
        return directory;
    }

    @Override
    public TaskManager getTaskManager() {
        return taskManager;
    }

    @Override
    public Collection<FaweMaskManager> getMaskManagers() {
        // Region protection integrations (FTB Chunks, Open Parties and Claims, ...) come later.
        return List.of();
    }

    @Override
    public String getPlatform() {
        return "NeoForge";
    }

    @Override
    public UUID getUUID(String name) {
        GameProfileCache cache = server.getProfileCache();
        return cache == null ? null : cache.get(name).map(GameProfile::getId).orElse(null);
    }

    @Override
    public String getName(UUID uuid) {
        GameProfileCache cache = server.getProfileCache();
        if (cache == null) {
            return null;
        }
        Optional<GameProfile> profile = cache.get(uuid);
        return profile.map(GameProfile::getName).orElse(null);
    }

    @Override
    public QueueHandler getQueueHandler() {
        return new NeoForgeQueueHandler();
    }

    @Override
    public Preloader getPreloader(boolean initialise) {
        // Paper-only on Bukkit as well (async chunk loading API); not available yet.
        return null;
    }

    @Override
    public FAWEPlatformAdapterImpl getPlatformAdapter() {
        // TODO(phase 3): send chunk packets for FAWE's chunk pipeline (Bukkit: NMSAdapter).
        return (chunk, mask, lighting) -> {
        };
    }

}

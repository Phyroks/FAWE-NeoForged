package com.fastasyncworldedit.neoforge;

import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;

/**
 * Entry point of the NeoForge platform. Server-only by design.
 */
@Mod(value = FaweNeoForgeMod.MOD_ID, dist = Dist.DEDICATED_SERVER)
public final class FaweNeoForgeMod {

    public static final String MOD_ID = "fastasyncworldedit";
    private static final Logger LOGGER = LogUtils.getLogger();

    public FaweNeoForgeMod(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        LOGGER.info("FastAsyncWorldEdit (NeoForge) constructed");
    }

    private void onServerStarted(ServerStartedEvent event) {
        LOGGER.info("FastAsyncWorldEdit (NeoForge) ready on Minecraft {}", event.getServer().getServerVersion());
    }

}

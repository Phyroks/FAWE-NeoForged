package com.fastasyncworldedit.neoforge.devprobe;

import com.mojang.authlib.GameProfile;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.world.block.BlockTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * {@code /faweprobe permtest}: checks permission overrides (/wea) with a fake, non-op player, since RCON only runs
 * commands as the console. Edits a 4x1x4 area at (300, -50, 300) as that player.
 */
final class PermTest {

    private PermTest() {
    }

    static void run(ServerLevel level, Consumer<String> report) {
        ServerPlayer fake = FakePlayerFactory.get(level,
                new GameProfile(UUID.nameUUIDFromBytes("fawe_permtest".getBytes()), "fawe_permtest"));
        StringBuilder out = new StringBuilder();
        Player player = NeoForgeAdapter.adaptPlayer(fake);
        out.append("before: regions=").append(player.hasPermission("fawe.bypass.regions"))
                .append(" unlimited=").append(player.hasPermission("fawe.limit.unlimited"));
        boolean toggled = player.togglePermission("fawe.bypass");
        // a new adapter instance, as every command gets one
        Player again = NeoForgeAdapter.adaptPlayer(fake);
        out.append(" | /wea -> ").append(toggled).append(": regions=").append(again.hasPermission("fawe.bypass.regions"))
                .append(" unlimited=").append(again.hasPermission("fawe.limit.unlimited"));
        Thread thread = new Thread(() -> {
            try {
                int bypassed = edit(level, again, "stone");
                boolean toggledBack = again.togglePermission("fawe.bypass");
                int restricted = edit(level, again, "dirt");
                out.append(" | edit bypassed=").append(bypassed)
                        .append(" | /wea -> ").append(toggledBack).append(": regions=")
                        .append(again.hasPermission("fawe.bypass.regions"))
                        .append(" edit restricted=").append(restricted)
                        .append(" | world: ").append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(
                                level.getBlockState(new net.minecraft.core.BlockPos(301, -50, 301)).getBlock()));
                again.togglePermission("fawe.bypass");
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(fake));
                out.append(" | after logout: regions=").append(NeoForgeAdapter.adaptPlayer(fake)
                        .hasPermission("fawe.bypass.regions"));
            } catch (Throwable t) {
                out.append(" | error: ").append(t);
            }
            report.accept(out.toString());
        }, "faweprobe-permtest");
        thread.start();
    }

    /**
     * @return changed blocks, or -1 if FAWE refused the edit
     */
    private static int edit(ServerLevel level, Player player, String block) throws Exception {
        try {
            return editUnchecked(level, player, block);
        } catch (com.fastasyncworldedit.core.internal.exception.FaweException e) {
            return -1;
        }
    }

    private static int editUnchecked(ServerLevel level, Player player, String block) throws Exception {
        try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                .world(NeoForgeAdapter.adapt(level))
                .actor(player)
                .build()) {
            return session.setBlocks(
                    (com.sk89q.worldedit.regions.Region) new CuboidRegion(
                            BlockVector3.at(300, -50, 300), BlockVector3.at(303, -50, 303)),
                    (com.sk89q.worldedit.function.pattern.Pattern) BlockTypes.get(block).getDefaultState());
        }
    }

}

package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.world.block.BlockTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ThreadingDetector;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.lang.reflect.Field;
import java.util.function.Consumer;

/**
 * {@code /faweprobe nodetector}: sections without a ThreadingDetector, as left by performance mods that remove it
 * (e.g. Lithium's chunk.no_locking). Removes it from the spawn chunks around (8, -50, 8), then runs a //set and a
 * //stack there off the main thread, like a player's command.
 */
final class NoDetectorTest {

    private NoDetectorTest() {
    }

    static void run(ServerLevel level, Consumer<String> report) {
        int removed = 0;
        try {
            Field field = PalettedContainer.class.getDeclaredField("threadingDetector");
            field.setAccessible(true);
            for (int cx = 0; cx <= 2; cx++) {
                for (int cz = 0; cz <= 2; cz++) {
                    LevelChunk chunk = level.getChunk(cx, cz);
                    for (LevelChunkSection section : chunk.getSections()) {
                        if (section.getStates().threadingDetector != null) {
                            field.set(section.getStates(), null);
                            removed++;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            report.accept("nodetector setup error: " + t);
            return;
        }
        int removedSections = removed;
        Thread thread = new Thread(() -> {
            StringBuilder out = new StringBuilder("nodetector removed=" + removedSections);
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(NeoForgeAdapter.adapt(level))
                    .build()) {
                CuboidRegion region = new CuboidRegion(BlockVector3.at(8, -50, 8), BlockVector3.at(11, -47, 11));
                int set = session.setBlocks((com.sk89q.worldedit.regions.Region) region,
                        (com.sk89q.worldedit.function.pattern.Pattern) BlockTypes.GOLD_BLOCK.getDefaultState());
                int stacked = session.stackCuboidRegion(region, BlockVector3.at(1, 0, 0), 5, true);
                out.append(" set=").append(set).append(" stacked=").append(stacked);
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("nodetector", t);
            }
            level.getServer().execute(() -> {
                // Put the detectors back: unlike the real mods, this test does not patch vanilla's own locking
                restore(level);
                report.accept(out + " world(28,-50,8)=" + BuiltInRegistries.BLOCK.getKey(
                        level.getBlockState(new BlockPos(28, -50, 8)).getBlock()));
            });
        }, "faweprobe-nodetector");
        thread.start();
    }

    private static void restore(ServerLevel level) {
        try {
            Field field = PalettedContainer.class.getDeclaredField("threadingDetector");
            field.setAccessible(true);
            for (int cx = 0; cx <= 2; cx++) {
                for (int cz = 0; cz <= 2; cz++) {
                    for (LevelChunkSection section : level.getChunk(cx, cz).getSections()) {
                        if (section.getStates().threadingDetector == null) {
                            field.set(section.getStates(), new ThreadingDetector("PalettedContainer"));
                        }
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            DevProbe.LOGGER.error("nodetector restore", e);
        }
    }

}

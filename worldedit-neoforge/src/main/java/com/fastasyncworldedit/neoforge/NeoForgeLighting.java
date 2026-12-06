package com.fastasyncworldedit.neoforge;

import com.fastasyncworldedit.core.extent.processor.lighting.Relighter;
import com.fastasyncworldedit.core.math.IntPair;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LightEngine;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Relighting for FAWE's chunk pipeline using the vanilla light engine.
 * <p>
 * FAWE's generic {@code NMSRelighter} writes light directly into the light engine's published data layers, which the
 * vanilla engine may replace on its next update, and produced wrong values in tests. Paper uses Starlight instead,
 * which NeoForge does not have. Here {@link NeoForgeGetBlocks} records every position whose light-relevant
 * properties changed and hands them to the vanilla engine as one task per chunk; the engine computes correct light,
 * persists it and sends light updates to clients itself.
 */
public final class NeoForgeLighting {

    private NeoForgeLighting() {
    }

    /**
     * Collect positions in one section whose light properties change from {@code oldArr} to {@code newArr}.
     *
     * @param oldArr previous FAWE ordinals of the section, {@code null} for an empty (all air) section
     */
    static void collectChanges(@Nullable int[] oldArr, int[] newArr, int chunkX, int chunkZ, int sectionY, LongArrayList out) {
        int bx = chunkX << 4;
        int by = sectionY << 4;
        int bz = chunkZ << 4;
        for (int i = 0; i < 4096; i++) {
            int oldOrdinal = oldArr == null ? BlockTypesCache.ReservedIDs.AIR : oldArr[i];
            if (NeoForgeBlockStateIds.lightChanged(oldOrdinal, newArr[i])) {
                out.add(BlockPos.asLong(bx + (i & 15), by + (i >> 8), bz + ((i >> 4) & 15)));
            }
        }
    }

    /**
     * Queue light checks on the vanilla light engine (thread-safe: tasks go through the engine's mailbox).
     *
     * @param sectionStatus section positions (as {@link SectionPos#asLong()}) whose emptiness changed, paired with
     *                      {@code emptyFlags}
     */
    static void schedule(
            ServerLevel level,
            LevelChunk chunk,
            int chunkX,
            int chunkZ,
            LongArrayList sectionStatus,
            boolean[] emptyFlags,
            LongArrayList positions
    ) {
        ThreadedLevelLightEngine engine = level.getChunkSource().getLightEngine();
        if (STARLIGHT_RELIGHT != null) {
            scheduleStarlight(level, engine, chunkX, chunkZ, sectionStatus, emptyFlags, positions);
            return;
        }
        for (int i = 0; i < sectionStatus.size(); i++) {
            engine.updateSectionStatus(SectionPos.of(sectionStatus.getLong(i)), emptyFlags[i]);
        }
        if (positions.isEmpty()) {
            return;
        }
        long[] toCheck = positions.toLongArray();
        engine.addTask(chunkX, chunkZ, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, () -> {
            // Vanilla's setBlockState updates the chunk's per-column sky light sources before checkBlock; the sky
            // engine relies on them. FAWE swaps whole sections, so recompute them for the chunk first.
            chunk.initializeLightSources();
            LightEngine<?, ?> blockEngine = engine.blockEngine;
            LightEngine<?, ?> skyEngine = engine.skyEngine;
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            for (long packed : toCheck) {
                pos.set(packed);
                if (blockEngine != null) {
                    blockEngine.checkBlock(pos);
                }
                if (skyEngine != null) {
                    skyEngine.checkBlock(pos);
                }
            }
        });
    }

    /**
     * Above this many changed positions in one chunk, Starlight relights the whole chunk instead of checking each.
     */
    private static final int STARLIGHT_RELIGHT_ABOVE = 512;

    /**
     * Moonrise's (Starlight's) {@code starlight$serverRelightChunks} on the light engine, or {@code null} without
     * Moonrise. Moonrise replaces the vanilla light engine: its {@code addTask} only throws, and the vanilla block and
     * sky engines are not in use. It adds the method to the game's class as it starts, so it is found by name.
     */
    @Nullable
    private static final MethodHandle STARLIGHT_RELIGHT = findStarlightRelight();

    @Nullable
    private static MethodHandle findStarlightRelight() {
        try {
            return MethodHandles.publicLookup().findVirtual(
                    ThreadedLevelLightEngine.class,
                    "starlight$serverRelightChunks",
                    MethodType.methodType(int.class, Collection.class, Consumer.class, IntConsumer.class)
            );
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /**
     * Whether Moonrise's Starlight does the lighting instead of the vanilla light engine.
     */
    public static boolean starlight() {
        return STARLIGHT_RELIGHT != null;
    }

    /**
     * The same as {@link #schedule} on a server that runs Moonrise. A few changed positions go to Starlight one by
     * one, as the game's own block changes do; Starlight sends the light updates itself. Many are a relight of the
     * whole chunk, after which the chunk is sent again, as Starlight's relight tells no client.
     */
    private static void scheduleStarlight(
            ServerLevel level,
            ThreadedLevelLightEngine engine,
            int chunkX,
            int chunkZ,
            LongArrayList sectionStatus,
            boolean[] emptyFlags,
            LongArrayList positions
    ) {
        long[] sections = sectionStatus.toLongArray();
        boolean[] empty = emptyFlags.clone();
        long[] toCheck = positions.toLongArray();
        // On the server thread, where the game itself tells the light engine of changes.
        level.getServer().execute(() -> {
            for (int i = 0; i < sections.length; i++) {
                engine.updateSectionStatus(SectionPos.of(sections[i]), empty[i]);
            }
            if (toCheck.length == 0) {
                return;
            }
            if (toCheck.length <= STARLIGHT_RELIGHT_ABOVE) {
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (long packed : toCheck) {
                    engine.checkBlock(pos.set(packed));
                }
                return;
            }
            Consumer<ChunkPos> relit = done ->
                    NeoForgePlatformAdapter.sendChunk(new IntPair(done.x, done.z), level, done.x, done.z);
            IntConsumer finished = count -> {
            };
            try {
                int ignored = (int) STARLIGHT_RELIGHT.invoke(engine, (Collection<ChunkPos>) List.of(new ChunkPos(chunkX, chunkZ)), relit, finished);
            } catch (Throwable e) {
                throw new IllegalStateException("Starlight could not relight chunk " + chunkX + "," + chunkZ, e);
            }
        });
    }

    /**
     * Relighter handed to FAWE's edit session. The actual work happens in {@link NeoForgeGetBlocks} while sections are
     * written, so this only satisfies FAWE's API ({@code RelightProcessor} rejects {@code NullRelighter}).
     */
    public static final class VanillaRelighter implements Relighter {

        private final ReentrantLock lock = new ReentrantLock();

        @Override
        public boolean addChunk(int cx, int cz, byte[] skipReason, int bitmask) {
            return true;
        }

        @Override
        public void addLightUpdate(int x, int y, int z) {
        }

        @Override
        public void fixLightingSafe(boolean sky) {
        }

        @Override
        public void clear() {
        }

        @Override
        public void removeLighting() {
        }

        @Override
        public void fixBlockLighting() {
        }

        @Override
        public void fixSkyLighting() {
        }

        @Override
        public boolean isEmpty() {
            return true;
        }

        @Override
        public ReentrantLock getLock() {
            return lock;
        }

        @Override
        public boolean isFinished() {
            return true;
        }

        @Override
        public void close() {
        }

    }

}

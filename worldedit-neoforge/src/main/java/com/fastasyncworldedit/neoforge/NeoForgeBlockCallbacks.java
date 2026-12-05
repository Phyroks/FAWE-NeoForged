package com.fastasyncworldedit.neoforge;

import com.sk89q.worldedit.neoforge.NeoForgeWorldEdit;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;

/**
 * Phase 4b: callbacks for blocks of other mods after FAWE's fast chunk writes.
 * <p>
 * FAWE swaps whole chunk sections and bypasses {@code LevelChunk#setBlockState}, so mods never see
 * {@code onRemove}/{@code onPlace}, block entities of placed blocks are only created lazily, and capability caches and
 * neighbours are not updated. {@link NeoForgeGetBlocks} records, per chunk, the positions whose old or new state is
 * flagged here, and runs the missing vanilla steps for just those positions on the main thread:
 * <ol>
 *     <li>before block entities from the edit are loaded: {@code onRemove} of the old state (mod blocks)</li>
 *     <li>afterwards: create the block entity if the new state has one (all blocks, as vanilla does, so machines and
 *     furnaces tick), {@code onPlace} of the new state, capability invalidation and neighbour updates (mod blocks)</li>
 * </ol>
 * Vanilla blocks only get their block entity: running their callbacks would change FAWE's behaviour (sand falls,
 * water flows, TNT ignites).
 */
public final class NeoForgeBlockCallbacks {

    private static final Logger LOGGER = LogManager.getLogger();

    /** New state needs a block entity. */
    static final byte HAS_BLOCK_ENTITY = 1;
    /** Mod block that overrides onPlace/onRemove or has a block entity. */
    static final byte MOD_CALLBACKS = 2;

    private static volatile byte[] flags;

    private NeoForgeBlockCallbacks() {
    }

    static boolean enabled() {
        NeoForgeWorldEdit mod = NeoForgeWorldEdit.inst;
        return mod != null && mod.getConfig().modCallbacks;
    }

    private static byte[] flags() {
        byte[] result = flags;
        return result != null ? result : initFlags();
    }

    private static synchronized byte[] initFlags() {
        if (flags != null) {
            return flags;
        }
        Map<Class<?>, Boolean> overridesCache = new HashMap<>();
        int length = NeoForgeBlockStateIds.ordinalCount();
        byte[] result = new byte[length];
        int modBlocks = 0;
        for (int ordinal = 0; ordinal < length; ordinal++) {
            BlockState state = NeoForgeBlockStateIds.stateOrNull(ordinal);
            if (state == null) {
                continue;
            }
            byte flag = 0;
            if (state.hasBlockEntity()) {
                flag |= HAS_BLOCK_ENTITY;
            }
            Block block = state.getBlock();
            if (!"minecraft".equals(BuiltInRegistries.BLOCK.getKey(block).getNamespace())
                    && (state.hasBlockEntity() || overridesCache.computeIfAbsent(block.getClass(),
                    NeoForgeBlockCallbacks::overridesPlaceOrRemove))) {
                flag |= MOD_CALLBACKS;
                modBlocks++;
            }
            result[ordinal] = flag;
        }
        LOGGER.info("Mod block callbacks: {} block states of other mods get onPlace/onRemove after FAWE edits", modBlocks);
        flags = result;
        return result;
    }

    private static boolean overridesPlaceOrRemove(Class<?> blockClass) {
        Class<?>[] params = {BlockState.class, Level.class, BlockPos.class, BlockState.class, boolean.class};
        for (Class<?> c = blockClass; c != null && c != Block.class && c != BlockBehaviour.class; c = c.getSuperclass()) {
            for (String name : new String[]{"onPlace", "onRemove"}) {
                try {
                    c.getDeclaredMethod(name, params);
                    return true;
                } catch (NoSuchMethodException ignored) {
                }
            }
        }
        return false;
    }

    /**
     * Record changed positions of one section that need callbacks.
     *
     * @param oldArr  previous FAWE ordinals, {@code null} for an empty section
     * @param changes receives {@code (long) oldOrdinal << 32 | newOrdinal}, parallel to {@code positions}
     */
    static void collect(
            @Nullable int[] oldArr,
            int[] newArr,
            int chunkX,
            int chunkZ,
            int sectionY,
            LongArrayList positions,
            LongArrayList changes
    ) {
        byte[] flags = flags();
        int bx = chunkX << 4;
        int by = sectionY << 4;
        int bz = chunkZ << 4;
        for (int i = 0; i < 4096; i++) {
            int oldOrdinal = oldArr == null ? 0 : oldArr[i];
            int newOrdinal = newArr[i];
            // Unchanged blocks with a block entity too: NeoForgeGetBlocks removed the block entities of all edited
            // positions before writing, so e.g. a chest set over a chest needs its block entity back
            if (oldOrdinal != newOrdinal
                    ? (flags[oldOrdinal] | flags[newOrdinal]) != 0
                    : (flags[newOrdinal] & HAS_BLOCK_ENTITY) != 0) {
                positions.add(BlockPos.asLong(bx + (i & 15), by + (i >> 8), bz + ((i >> 4) & 15)));
                changes.add((long) oldOrdinal << 32 | newOrdinal);
            }
        }
    }

    /**
     * Main thread, before block entities of the edit are loaded: {@code onRemove} of replaced mod blocks.
     */
    static void beforeTiles(ServerLevel level, LevelChunk chunk, LongArrayList positions, LongArrayList changes) {
        byte[] flags = flags();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < positions.size(); i++) {
            long change = changes.getLong(i);
            int oldOrdinal = (int) (change >>> 32);
            int newOrdinal = (int) change;
            if ((flags[oldOrdinal] & MOD_CALLBACKS) == 0 || oldOrdinal == newOrdinal) {
                continue; // unchanged blocks get no callbacks, as with vanilla setBlock
            }
            pos.set(positions.getLong(i));
            BlockState newState = NeoForgeBlockStateIds.stateOrAir(newOrdinal);
            if (chunk.getBlockState(pos) != newState) {
                continue; // changed again in the meantime
            }
            try {
                NeoForgeBlockStateIds.stateOrAir(oldOrdinal).onRemove(level, pos.immutable(), newState, false);
            } catch (Throwable t) {
                LOGGER.warn("onRemove failed at {} ({})", pos, NeoForgeBlockStateIds.stateOrAir(oldOrdinal), t);
            }
        }
    }

    /**
     * Main thread, after block entities of the edit are loaded: create missing block entities, then {@code onPlace},
     * capability invalidation and neighbour updates for mod blocks.
     */
    static void afterTiles(ServerLevel level, LevelChunk chunk, LongArrayList positions, LongArrayList changes) {
        byte[] flags = flags();
        for (int i = 0; i < positions.size(); i++) {
            long change = changes.getLong(i);
            int oldOrdinal = (int) (change >>> 32);
            int newOrdinal = (int) change;
            BlockPos pos = BlockPos.of(positions.getLong(i));
            BlockState newState = NeoForgeBlockStateIds.stateOrAir(newOrdinal);
            if (chunk.getBlockState(pos) != newState) {
                continue;
            }
            try {
                if ((flags[newOrdinal] & HAS_BLOCK_ENTITY) != 0) {
                    // like LevelChunk#setBlockState: create, register (ticker) and onLoad the block entity
                    chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE);
                }
                if (oldOrdinal == newOrdinal) {
                    continue;
                }
                if ((flags[newOrdinal] & MOD_CALLBACKS) != 0) {
                    newState.onPlace(level, pos, NeoForgeBlockStateIds.stateOrAir(oldOrdinal), false);
                }
                if (((flags[oldOrdinal] | flags[newOrdinal]) & MOD_CALLBACKS) != 0) {
                    level.invalidateCapabilities(pos);
                    level.updateNeighborsAt(pos, newState.getBlock());
                }
            } catch (Throwable t) {
                LOGGER.warn("Block callbacks failed at {} ({})", pos, newState, t);
            }
        }
    }

}

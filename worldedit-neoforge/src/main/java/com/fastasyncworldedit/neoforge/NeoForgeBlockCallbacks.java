package com.fastasyncworldedit.neoforge;

import com.sk89q.worldedit.neoforge.NeoForgeWorldEdit;
import com.sk89q.worldedit.util.SideEffect;
import com.sk89q.worldedit.util.SideEffectSet;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 4b: callbacks for blocks of other mods after FAWE's fast chunk writes.
 * <p>
 * FAWE swaps whole chunk sections and bypasses {@code LevelChunk#setBlockState}, so mods never see
 * {@code onRemove}/{@code onPlace}, block entities of placed blocks are only created lazily, and capability caches and
 * neighbours are not updated. {@link NeoForgeGetBlocks} records, per chunk, the positions that need more than the fast
 * write ({@link #begin}, {@link #collect}), and the missing steps run for just those positions on the main thread:
 * <ol>
 *     <li>{@link #beforeTiles}, before block entities from the edit are loaded: {@code onRemove} of replaced mod blocks;
 *     positions on the vanilla path get their old state back and go through {@code Level#setBlock}</li>
 *     <li>{@link #afterTiles}: create the block entity if the new state has one (all blocks, as vanilla does, so
 *     machines and furnaces tick), {@code onPlace} of the new state, capability invalidation and neighbour updates
 *     (mod blocks); mod blocks next to changed vanilla blocks get {@code neighborChanged} and a shape update</li>
 * </ol>
 * Vanilla blocks only get their block entity: running their callbacks would change FAWE's behaviour (sand falls,
 * water flows, TNT ignites). The vanilla path is for blocks listed in {@code fawe-vanilla-path} and, with
 * {@code //perf neighbors on}, for every block a player changes (correctness over speed).
 */
public final class NeoForgeBlockCallbacks {

    private static final Logger LOGGER = LogManager.getLogger();

    /** State has a block entity. */
    static final byte HAS_BLOCK_ENTITY = 1;
    /** Mod block that overrides onPlace/onRemove or has a block entity. */
    static final byte MOD_CALLBACKS = 2;
    /** Block listed in fawe-vanilla-path. */
    static final byte VANILLA_PATH = 4;
    /** Mod block that reacts to neighbours (neighborChanged/updateShape, onPlace/onRemove or a block entity). */
    static final byte NEIGHBOR_LISTENER = 8;

    /** Marks a change that goes through Level#setBlock. Ordinals are positive, so bit 63 is free. */
    private static final long VANILLA_MARK = 1L << 63;
    private static final int NEIGHBOR_RECURSION = 511;

    private static volatile byte[] flags;
    private static boolean anyVanillaPath;

    private NeoForgeBlockCallbacks() {
    }

    /**
     * Positions of one chunk edit that need work on the main thread.
     */
    static final class Changes {

        private final boolean allVanilla;
        private final int mask;
        private final LongArrayList positions = new LongArrayList();
        /** {@code (long) oldOrdinal << 32 | newOrdinal}, plus {@link #VANILLA_MARK}; parallel to positions. */
        private final LongArrayList changes = new LongArrayList();
        /** Sections with changed vanilla blocks, and a 4096-bit set of those positions per section. */
        private final IntArrayList neighbourSections = new IntArrayList();
        private final List<long[]> neighbourBits = new ArrayList<>();

        private Changes(boolean allVanilla, int mask) {
            this.allVanilla = allVanilla;
            this.mask = mask;
        }

        boolean isEmpty() {
            return positions.isEmpty() && neighbourSections.isEmpty();
        }

    }

    /**
     * @return a collector for one chunk edit, {@code null} if nothing beyond the fast write is needed
     */
    @Nullable
    static Changes begin(SideEffectSet sideEffects) {
        NeoForgeWorldEdit mod = NeoForgeWorldEdit.inst;
        if (mod == null) {
            return null;
        }
        boolean modCallbacks = mod.getConfig().modCallbacks;
        // Per player: //perf neighbors on sends everything through Level#setBlock
        boolean allVanilla = sideEffects.shouldApply(SideEffect.NEIGHBORS);
        flags();
        if (!modCallbacks && !allVanilla && !anyVanillaPath) {
            return null;
        }
        int mask = VANILLA_PATH;
        if (modCallbacks) {
            mask |= HAS_BLOCK_ENTITY | MOD_CALLBACKS | NEIGHBOR_LISTENER;
        } else if (allVanilla) {
            mask |= HAS_BLOCK_ENTITY;
        }
        return new Changes(allVanilla, mask);
    }

    private static byte[] flags() {
        byte[] result = flags;
        return result != null ? result : initFlags();
    }

    private static synchronized byte[] initFlags() {
        if (flags != null) {
            return flags;
        }
        NeoForgeWorldEdit mod = NeoForgeWorldEdit.inst;
        Set<String> vanillaPath = mod != null ? mod.getConfig().vanillaPath : Set.of();
        Map<Class<?>, Boolean> placeOrRemove = new HashMap<>();
        Map<Class<?>, Boolean> neighbourMethods = new HashMap<>();
        int length = NeoForgeBlockStateIds.ordinalCount();
        byte[] result = new byte[length];
        int modBlocks = 0;
        int vanillaPathStates = 0;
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
            ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
            if (!"minecraft".equals(key.getNamespace())) {
                if (state.hasBlockEntity() || placeOrRemove.computeIfAbsent(block.getClass(),
                        NeoForgeBlockCallbacks::overridesPlaceOrRemove)) {
                    flag |= MOD_CALLBACKS | NEIGHBOR_LISTENER;
                    modBlocks++;
                } else if (neighbourMethods.computeIfAbsent(block.getClass(),
                        NeoForgeBlockCallbacks::overridesNeighbourMethods)) {
                    flag |= NEIGHBOR_LISTENER;
                }
            }
            if (!vanillaPath.isEmpty() && (vanillaPath.contains(key.toString()) || vanillaPath.contains(key.getNamespace()))) {
                flag |= VANILLA_PATH;
                vanillaPathStates++;
            }
            result[ordinal] = flag;
        }
        LOGGER.info("Mod block callbacks: {} block states of other mods get onPlace/onRemove after FAWE edits, {} always use "
                + "the vanilla setBlock path (fawe-vanilla-path={})", modBlocks, vanillaPathStates, vanillaPath);
        anyVanillaPath = vanillaPathStates > 0;
        flags = result;
        return result;
    }

    private static boolean overridesPlaceOrRemove(Class<?> blockClass) {
        Class<?>[] params = {BlockState.class, Level.class, BlockPos.class, BlockState.class, boolean.class};
        return overrides(blockClass, "onPlace", params) || overrides(blockClass, "onRemove", params);
    }

    private static boolean overridesNeighbourMethods(Class<?> blockClass) {
        return overrides(blockClass, "neighborChanged",
                BlockState.class, Level.class, BlockPos.class, Block.class, BlockPos.class, boolean.class)
                || overrides(blockClass, "updateShape",
                BlockState.class, Direction.class, BlockState.class, LevelAccessor.class, BlockPos.class, BlockPos.class);
    }

    private static boolean overrides(Class<?> blockClass, String name, Class<?>... params) {
        for (Class<?> c = blockClass; c != null && c != Block.class && c != BlockBehaviour.class; c = c.getSuperclass()) {
            try {
                c.getDeclaredMethod(name, params);
                return true;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return false;
    }

    private static int flagsOf(byte[] flags, BlockState state) {
        int[] toOrdinal = NeoForgeBlockStateIds.ibdToOrdinal();
        int id = Block.getId(state);
        return id >= 0 && id < toOrdinal.length ? flags[toOrdinal[id]] : 0;
    }

    /**
     * Record changed positions of one section that need work on the main thread.
     *
     * @param oldArr previous FAWE ordinals, {@code null} for an empty section
     */
    static void collect(Changes changes, @Nullable int[] oldArr, int[] newArr, int chunkX, int chunkZ, int sectionY) {
        byte[] flags = flags();
        int mask = changes.mask;
        boolean neighbours = (mask & NEIGHBOR_LISTENER) != 0;
        long[] neighbourBits = null;
        int bx = chunkX << 4;
        int by = sectionY << 4;
        int bz = chunkZ << 4;
        for (int i = 0; i < 4096; i++) {
            int oldOrdinal = oldArr == null ? BlockTypesCache.ReservedIDs.AIR : oldArr[i];
            int newOrdinal = newArr[i];
            long change = (long) oldOrdinal << 32 | newOrdinal;
            if (oldOrdinal != newOrdinal) {
                int flag = (flags[oldOrdinal] | flags[newOrdinal]) & mask;
                if (changes.allVanilla || (flag & VANILLA_PATH) != 0) {
                    change |= VANILLA_MARK;
                } else {
                    if (neighbours && (flag & MOD_CALLBACKS) == 0) {
                        // vanilla change: mod blocks next to it may need neighborChanged (see notifyNeighbours)
                        if (neighbourBits == null) {
                            neighbourBits = new long[64];
                        }
                        neighbourBits[i >> 6] |= 1L << i;
                    }
                    if (flag == 0) {
                        continue;
                    }
                }
            } else if ((flags[newOrdinal] & mask & HAS_BLOCK_ENTITY) == 0) {
                continue;
            }
            // Unchanged blocks with a block entity too: NeoForgeGetBlocks removed the block entities of all edited
            // positions before writing, so e.g. a chest set over a chest needs its block entity back
            changes.positions.add(BlockPos.asLong(bx + (i & 15), by + (i >> 8), bz + ((i >> 4) & 15)));
            changes.changes.add(change);
        }
        if (neighbourBits != null) {
            changes.neighbourSections.add(sectionY);
            changes.neighbourBits.add(neighbourBits);
        }
    }

    /**
     * Main thread, before block entities of the edit are loaded: {@code onRemove} of replaced mod blocks, and
     * {@code Level#setBlock} for positions on the vanilla path.
     */
    static void beforeTiles(ServerLevel level, LevelChunk chunk, Changes changes) {
        byte[] flags = flags();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < changes.positions.size(); i++) {
            long change = changes.changes.getLong(i);
            boolean vanillaPath = (change & VANILLA_MARK) != 0;
            int oldOrdinal = (int) ((change & ~VANILLA_MARK) >>> 32);
            int newOrdinal = (int) change;
            if (oldOrdinal == newOrdinal || !vanillaPath && (flags[oldOrdinal] & MOD_CALLBACKS) == 0) {
                continue; // unchanged blocks get no callbacks, as with vanilla setBlock
            }
            pos.set(changes.positions.getLong(i));
            BlockState newState = NeoForgeBlockStateIds.stateOrAir(newOrdinal);
            if (chunk.getBlockState(pos) != newState) {
                continue; // changed again in the meantime
            }
            BlockState oldState = NeoForgeBlockStateIds.stateOrAir(oldOrdinal);
            try {
                if (vanillaPath) {
                    // Undo the fast write for this block (no callbacks), then let vanilla place it with everything that
                    // belongs to it: onRemove/onPlace, block entity, neighbour and shape updates, mixins of other mods
                    LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(pos.getY()));
                    section.setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, oldState, false);
                    level.setBlock(pos.immutable(), newState, Block.UPDATE_ALL);
                } else {
                    oldState.onRemove(level, pos.immutable(), newState, false);
                }
            } catch (Throwable t) {
                LOGGER.warn("Block change failed at {} ({} -> {})", pos, oldState, newState, t);
            }
        }
    }

    /**
     * Main thread, after block entities of the edit are loaded: create missing block entities, then {@code onPlace},
     * capability invalidation and neighbour updates for mod blocks, and neighbour updates for mod blocks next to
     * changed vanilla blocks.
     */
    static void afterTiles(ServerLevel level, LevelChunk chunk, Changes changes) {
        byte[] flags = flags();
        for (int i = 0; i < changes.positions.size(); i++) {
            long change = changes.changes.getLong(i);
            if ((change & VANILLA_MARK) != 0) {
                continue; // done by Level#setBlock
            }
            int oldOrdinal = (int) (change >>> 32);
            int newOrdinal = (int) change;
            BlockPos pos = BlockPos.of(changes.positions.getLong(i));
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
                int flag = flags[oldOrdinal] | flags[newOrdinal];
                if ((flags[newOrdinal] & MOD_CALLBACKS) != 0) {
                    newState.onPlace(level, pos, NeoForgeBlockStateIds.stateOrAir(oldOrdinal), false);
                }
                if ((flag & (MOD_CALLBACKS | HAS_BLOCK_ENTITY)) != 0) {
                    // e.g. pipes next to a chest that was removed
                    level.invalidateCapabilities(pos);
                }
                if ((flag & MOD_CALLBACKS) != 0) {
                    level.updateNeighborsAt(pos, newState.getBlock());
                }
            } catch (Throwable t) {
                LOGGER.warn("Block callbacks failed at {} ({})", pos, newState, t);
            }
        }
        notifyNeighbours(level, chunk, changes, flags);
    }

    /**
     * Mod blocks next to changed vanilla blocks get {@code neighborChanged} and a shape update, like after
     * {@code Level#setBlock} (e.g. a cable next to stone that was set). Only sections whose palette contains such a
     * mod block are scanned, so edits away from mod blocks cost a few palette checks per section.
     */
    private static void notifyNeighbours(ServerLevel level, LevelChunk chunk, Changes changes, byte[] flags) {
        if (changes.neighbourSections.isEmpty()) {
            return;
        }
        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        // index = Direction#get3DDataValue: down, up, north (-z), south (+z), west (-x), east (+x)
        LevelChunk[] chunks = new LevelChunk[6];
        chunks[Direction.DOWN.get3DDataValue()] = chunk;
        chunks[Direction.UP.get3DDataValue()] = chunk;
        chunks[Direction.NORTH.get3DDataValue()] = level.getChunkSource().getChunkNow(chunkX, chunkZ - 1);
        chunks[Direction.SOUTH.get3DDataValue()] = level.getChunkSource().getChunkNow(chunkX, chunkZ + 1);
        chunks[Direction.WEST.get3DDataValue()] = level.getChunkSource().getChunkNow(chunkX - 1, chunkZ);
        chunks[Direction.EAST.get3DDataValue()] = level.getChunkSource().getChunkNow(chunkX + 1, chunkZ);
        boolean[] faceHasListener = new boolean[6];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos neighbour = new BlockPos.MutableBlockPos();
        for (int s = 0; s < changes.neighbourSections.size(); s++) {
            int sectionY = changes.neighbourSections.getInt(s);
            boolean selfHasListener = hasListener(chunk, sectionY, flags);
            boolean any = selfHasListener;
            for (Direction direction : Direction.values()) {
                int sy = sectionY + direction.getStepY();
                LevelChunk other = chunks[direction.get3DDataValue()];
                boolean has = other != null && hasListener(other, sy, flags);
                faceHasListener[direction.get3DDataValue()] = has;
                any |= has;
            }
            if (!any) {
                continue;
            }
            long[] bits = changes.neighbourBits.get(s);
            for (int word = 0; word < 64; word++) {
                long w = bits[word];
                while (w != 0) {
                    int i = word << 6 | Long.numberOfTrailingZeros(w);
                    w &= w - 1;
                    int lx = i & 15;
                    int ly = i >> 8;
                    int lz = (i >> 4) & 15;
                    pos.set((chunkX << 4) + lx, (sectionY << 4) + ly, (chunkZ << 4) + lz);
                    BlockState changed = null;
                    for (Direction direction : Direction.values()) {
                        boolean inside = switch (direction) {
                            case DOWN -> ly > 0;
                            case UP -> ly < 15;
                            case NORTH -> lz > 0;
                            case SOUTH -> lz < 15;
                            case WEST -> lx > 0;
                            case EAST -> lx < 15;
                        };
                        if (inside ? !selfHasListener : !faceHasListener[direction.get3DDataValue()]) {
                            continue;
                        }
                        neighbour.setWithOffset(pos, direction);
                        LevelChunk target = inside ? chunk : chunks[direction.get3DDataValue()];
                        BlockState neighbourState = target.getBlockState(neighbour);
                        if ((flagsOf(flags, neighbourState) & NEIGHBOR_LISTENER) == 0) {
                            continue;
                        }
                        if (changed == null) {
                            changed = chunk.getBlockState(pos);
                        }
                        try {
                            BlockPos from = pos.immutable();
                            BlockPos to = neighbour.immutable();
                            level.neighborChanged(to, changed.getBlock(), from);
                            level.neighborShapeChanged(direction.getOpposite(), changed, to, from, Block.UPDATE_ALL,
                                    NEIGHBOR_RECURSION);
                        } catch (Throwable t) {
                            LOGGER.warn("Neighbour update failed at {} ({})", neighbour, neighbourState, t);
                        }
                    }
                }
            }
        }
    }

    private static boolean hasListener(LevelChunk chunk, int sectionY, byte[] flags) {
        int index = chunk.getSectionIndexFromSectionY(sectionY);
        if (index < 0 || index >= chunk.getSectionsCount()) {
            return false;
        }
        LevelChunkSection section = chunk.getSection(index);
        return !section.hasOnlyAir() && section.maybeHas(state -> (flagsOf(flags, state) & NEIGHBOR_LISTENER) != 0);
    }

}

package com.fastasyncworldedit.neoforge;

import com.sk89q.worldedit.internal.util.LogManagerCompat;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Maps FAWE block-state ordinals to Minecraft block-state ids and back.
 * <p>
 * Upstream WorldEdit uses Minecraft's state id as {@code BlockState#getInternalId()}. FAWE does not: its internal
 * id / ordinal come from {@link BlockTypesCache}. Passing FAWE's id to {@code Block.stateById} yields an arbitrary
 * wrong block, so - like the Paper adapter's {@code ibdToOrdinal}/{@code ordinalToIbdID} - we keep explicit tables.
 */
public final class NeoForgeBlockStateIds {

    private static final Logger LOGGER = LogManagerCompat.getLogger();
    private static final int MISSING = -1;

    private static volatile int[] ordinalToMinecraft;
    private static volatile int[] minecraftToOrdinal;
    // Same tables with MISSING replaced by 0, in the shape the palette code (NeoForgePlatformAdapter) expects
    private static int[] paletteOrdinalToMinecraft;
    private static int[] paletteMinecraftToOrdinal;
    private static net.minecraft.world.level.block.state.BlockState[] ordinalToState;

    private NeoForgeBlockStateIds() {
    }

    private static void init() {
        if (ordinalToMinecraft != null) {
            return;
        }
        synchronized (NeoForgeBlockStateIds.class) {
            if (ordinalToMinecraft != null) {
                return;
            }
            BlockState[] states = BlockTypesCache.states;
            int[] toMinecraft = new int[states.length];
            int[] toOrdinal = new int[Block.BLOCK_STATE_REGISTRY.size()];
            var toState = new net.minecraft.world.level.block.state.BlockState[states.length];
            Arrays.fill(toMinecraft, MISSING);
            Arrays.fill(toOrdinal, MISSING);
            var blockLookup = BuiltInRegistries.BLOCK.asLookup();
            int unmapped = 0;
            for (BlockState state : states) {
                if (state == null) {
                    continue;
                }
                net.minecraft.world.level.block.state.BlockState minecraft;
                try {
                    minecraft = BlockStateParser.parseForBlock(blockLookup, state.getAsString(), false).blockState();
                } catch (Exception e) {
                    // e.g. FAWE's reserved ids, which have no Minecraft counterpart
                    unmapped++;
                    continue;
                }
                // BlockState resolves its material lazily and only then switches to reading NBT for block entities
                // (CompoundInput.CONTAINER); without this, copies of chests/signs lose their contents.
                state.getMaterial();
                int id = Block.getId(minecraft);
                toMinecraft[state.getOrdinal()] = id;
                toOrdinal[id] = state.getOrdinal();
                toState[state.getOrdinal()] = minecraft;
            }
            long missingMinecraft = Arrays.stream(toOrdinal).filter(i -> i == MISSING).count();
            LOGGER.info("Mapped {} FAWE block states to Minecraft ({} without counterpart, {} Minecraft states unmapped)",
                    states.length - unmapped, unmapped, missingMinecraft);
            paletteOrdinalToMinecraft = Arrays.stream(toMinecraft).map(i -> i == MISSING ? 0 : i).toArray();
            paletteMinecraftToOrdinal = Arrays.stream(toOrdinal).map(i -> i == MISSING ? 0 : i).toArray();
            ordinalToState = toState;
            minecraftToOrdinal = toOrdinal;
            ordinalToMinecraft = toMinecraft;
        }
    }

    /**
     * @return the Minecraft state, or {@code null} if FAWE's state has no counterpart
     */
    @Nullable
    public static net.minecraft.world.level.block.state.BlockState toMinecraft(BlockState state) {
        return toMinecraft(state.getOrdinal());
    }

    @Nullable
    public static net.minecraft.world.level.block.state.BlockState toMinecraft(int ordinal) {
        init();
        return ordinal >= 0 && ordinal < ordinalToState.length ? ordinalToState[ordinal] : null;
    }

    /**
     * @return FAWE's state, or {@code null} if the Minecraft state is unknown to FAWE
     */
    @Nullable
    public static BlockState toFawe(net.minecraft.world.level.block.state.BlockState state) {
        init();
        int id = Block.getId(state);
        int ordinal = id >= 0 && id < minecraftToOrdinal.length ? minecraftToOrdinal[id] : MISSING;
        return ordinal == MISSING ? null : BlockTypesCache.states[ordinal];
    }

    /**
     * FAWE ordinal of a Minecraft state, as used in FAWE's {@code int[]} chunk sections.
     *
     * @throws IllegalStateException for states FAWE does not know (e.g. registered after FAWE built its block state
     *                               table), so they are never copied or overwritten as a different block
     */
    public static int toOrdinal(@Nullable net.minecraft.world.level.block.state.BlockState state) {
        if (state == null) {
            return BlockTypesCache.ReservedIDs.AIR;
        }
        init();
        int id = Block.getId(state);
        int ordinal = id >= 0 && id < minecraftToOrdinal.length ? minecraftToOrdinal[id] : MISSING;
        if (ordinal == MISSING) {
            throw unsupported(state);
        }
        return ordinal;
    }

    static IllegalStateException unsupported(net.minecraft.world.level.block.state.BlockState state) {
        return new IllegalStateException("Block " + BuiltInRegistries.BLOCK.getKey(state.getBlock()) + " is not known "
                + "to FAWE; refusing to edit a chunk that contains it");
    }

    /**
     * Number of FAWE ordinals (size of tables indexed by ordinal).
     */
    static int ordinalCount() {
        init();
        return ordinalToState.length;
    }

    /**
     * Minecraft state of a FAWE ordinal, {@code null} for reserved ids or states without counterpart.
     */
    @Nullable
    static net.minecraft.world.level.block.state.BlockState stateOrNull(int ordinal) {
        init();
        return ordinal < ordinalToState.length ? ordinalToState[ordinal] : null;
    }

    static net.minecraft.world.level.block.state.BlockState stateOrAir(int ordinal) {
        var state = stateOrNull(ordinal);
        return state != null ? state : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
    }

    private static volatile int[] lightKeys;

    /**
     * Whether replacing {@code oldOrdinal} by {@code newOrdinal} can change light, i.e. the vanilla light engine has to
     * re-check that position.
     */
    public static boolean lightChanged(int oldOrdinal, int newOrdinal) {
        if (oldOrdinal == newOrdinal) {
            return false;
        }
        int[] keys = lightKeys;
        if (keys == null) {
            keys = initLightKeys();
        }
        int oldKey = keys[Math.max(oldOrdinal, BlockTypesCache.ReservedIDs.AIR)];
        int newKey = keys[Math.max(newOrdinal, BlockTypesCache.ReservedIDs.AIR)];
        // Blocks whose light occlusion depends on their shape (slabs, stairs, ...) always need a check
        return oldKey != newKey || (oldKey & SHAPE_DEPENDENT) != 0;
    }

    private static final int SHAPE_DEPENDENT = 1 << 9;

    private static synchronized int[] initLightKeys() {
        if (lightKeys != null) {
            return lightKeys;
        }
        init();
        var getter = net.minecraft.world.level.EmptyBlockGetter.INSTANCE;
        var pos = net.minecraft.core.BlockPos.ZERO;
        int[] keys = new int[ordinalToState.length];
        for (int ordinal = 0; ordinal < keys.length; ordinal++) {
            var state = ordinalToState[ordinal];
            if (state == null) {
                state = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
            }
            keys[ordinal] = state.getLightEmission()
                    | state.getLightBlock(getter, pos) << 4
                    | (state.propagatesSkylightDown(getter, pos) ? 1 << 8 : 0)
                    | (state.useShapeForLightOcclusion() ? SHAPE_DEPENDENT : 0);
        }
        lightKeys = keys;
        return keys;
    }

    /**
     * Minecraft state id -> FAWE ordinal (unknown -> 0). Do not modify.
     */
    public static int[] ibdToOrdinal() {
        init();
        return paletteMinecraftToOrdinal;
    }

    /**
     * FAWE ordinal -> Minecraft state id (unknown -> 0). Do not modify.
     */
    public static int[] ordinalToIbd() {
        init();
        return paletteOrdinalToMinecraft;
    }

}

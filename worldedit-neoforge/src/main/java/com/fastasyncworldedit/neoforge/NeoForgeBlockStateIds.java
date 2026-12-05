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
                int id = Block.getId(minecraft);
                toMinecraft[state.getOrdinal()] = id;
                toOrdinal[id] = state.getOrdinal();
            }
            long missingMinecraft = Arrays.stream(toOrdinal).filter(i -> i == MISSING).count();
            LOGGER.info("Mapped {} FAWE block states to Minecraft ({} without counterpart, {} Minecraft states unmapped)",
                    states.length - unmapped, unmapped, missingMinecraft);
            minecraftToOrdinal = toOrdinal;
            ordinalToMinecraft = toMinecraft;
        }
    }

    /**
     * @return the Minecraft state, or {@code null} if FAWE's state has no counterpart
     */
    @Nullable
    public static net.minecraft.world.level.block.state.BlockState toMinecraft(BlockState state) {
        init();
        int ordinal = state.getOrdinal();
        int id = ordinal < ordinalToMinecraft.length ? ordinalToMinecraft[ordinal] : MISSING;
        return id == MISSING ? null : Block.stateById(id);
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

}

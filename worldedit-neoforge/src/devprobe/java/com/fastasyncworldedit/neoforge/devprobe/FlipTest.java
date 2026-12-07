package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.function.Consumer;

/**
 * {@code /faweprobe fliptest}: copies Create: Copycats+ blocks with a clipboard flipped along x and along y (like
 * //copy, //flip, //paste) and reports their states next to the expected ones, and whether the material of
 * multi-state copycats (byte, slab) moved with its part. Needs Create and Copycats+ in run/mods.
 */
final class FlipTest {

    private static final BlockPos SOURCE = new BlockPos(40, -50, 8);
    private static final String[] STATES = {
            "copycats:copycat_vertical_step[facing=north]",
            "copycats:copycat_byte[top_northeast=true]",
            "copycats:copycat_half_panel[facing=up,offset=east]",
            "copycats:copycat_vertical_stairs[facing=north,side=left]",
            "copycats:copycat_slab[axis=x,type=bottom]",
            "copycats:copycat_slab[axis=y,type=bottom]",
    };
    // Part that gets a gold material before the flip (null: no material)
    private static final String[] GOLD_BEFORE = {null, "top_northeast", null, null, "bottom", "bottom"};

    // states: what the blocks have to look like after the flip, null: what Minecraft's own mirror along x gives
    private record Flip(String name, AffineTransform transform, BlockPos target, String[] states, String[] gold) {
    }

    private static final Flip[] FLIPS = {
            new Flip("x", new AffineTransform().scale(-1, 1, 1), new BlockPos(60, -50, 8), null, new String[]{null, "top_northwest", null, null, "top", "bottom"}),
            new Flip("y", new AffineTransform().scale(1, -1, 1), new BlockPos(40, -46, 12), new String[]{
                    "copycats:copycat_vertical_step[facing=north]",
                    "copycats:copycat_byte[bottom_northeast=true]",
                    "copycats:copycat_half_panel[facing=down,offset=east]",
                    "copycats:copycat_vertical_stairs[facing=north,side=left]",
                    "copycats:copycat_slab[axis=x,type=bottom]",
                    "copycats:copycat_slab[axis=y,type=top]",
            }, new String[]{null, "bottom_northeast", null, null, "bottom", "top"}),
    };

    private FlipTest() {
    }

    static void run(ServerLevel level, Consumer<String> report) {
        HolderLookup<Block> blocks = level.holderLookup(Registries.BLOCK);
        try {
            for (int i = 0; i < STATES.length; i++) {
                level.setBlock(SOURCE.east(i), parse(blocks, STATES[i]), Block.UPDATE_CLIENTS);
                for (Flip flip : FLIPS) {
                    level.setBlock(target(flip, i), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
            for (int i = 0; i < STATES.length; i++) {
                if (GOLD_BEFORE[i] == null) {
                    continue;
                }
                BlockEntity entity = level.getBlockEntity(SOURCE.east(i));
                CompoundTag tag = entity.saveWithoutMetadata(level.registryAccess());
                tag.put("material_data", TagParser.parseTag(
                        "{" + GOLD_BEFORE[i] + ":{material:{Name:\"minecraft:gold_block\"},enableCT:1b}}"));
                entity.loadWithComponents(tag, level.registryAccess());
                entity.setChanged();
            }
        } catch (Throwable t) {
            report.accept("fliptest setup error: " + t);
            DevProbe.LOGGER.error("fliptest", t);
            return;
        }
        Thread thread = new Thread(() -> {
            StringBuilder out = new StringBuilder("fliptest");
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(NeoForgeAdapter.adapt(level))
                    .build()) {
                CuboidRegion region = new CuboidRegion(NeoForgeAdapter.adapt(SOURCE),
                        NeoForgeAdapter.adapt(SOURCE.east(STATES.length - 1)));
                BlockArrayClipboard clipboard = new BlockArrayClipboard(region);
                clipboard.setOrigin(region.getMinimumPoint());
                Operations.complete(new ForwardExtentCopy(session, region, clipboard, region.getMinimumPoint()));
                for (Flip flip : FLIPS) {
                    ClipboardHolder holder = new ClipboardHolder(clipboard);
                    holder.setTransform(flip.transform());
                    Operations.complete(holder.createPaste(session).to(NeoForgeAdapter.adapt(flip.target())).build());
                }
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("fliptest", t);
            }
            level.getServer().execute(() -> {
                for (Flip flip : FLIPS) {
                    check(level, blocks, flip, out);
                }
                report.accept(out.toString());
            });
        }, "faweprobe-fliptest");
        thread.start();
    }

    private static void check(ServerLevel level, HolderLookup<Block> blocks, Flip flip, StringBuilder out) {
        StringBuilder details = new StringBuilder();
        int ok = 0;
        int materials = 0;
        int materialsOk = 0;
        for (int i = 0; i < STATES.length; i++) {
            BlockPos pos = target(flip, i);
            BlockState actual = level.getBlockState(pos);
            BlockState expected;
            try {
                expected = flip.states() == null ? parse(blocks, STATES[i]).mirror(Mirror.FRONT_BACK)
                        : parse(blocks, flip.states()[i]);
            } catch (Exception e) {
                details.append("\n  ").append(STATES[i]).append(": ").append(e.getMessage());
                continue;
            }
            if (expected == actual) {
                ok++;
            } else {
                details.append("\n  ").append(STATES[i]).append(": expected ").append(expected)
                        .append(" got ").append(actual);
            }
            if (flip.gold()[i] == null) {
                continue;
            }
            materials++;
            BlockEntity flipped = level.getBlockEntity(pos);
            CompoundTag data = flipped == null ? new CompoundTag()
                    : flipped.saveWithoutMetadata(level.registryAccess()).getCompound("material_data");
            List<String> gold = data.getAllKeys().stream()
                    .filter(key -> data.getCompound(key).getCompound("material").getString("Name")
                            .equals("minecraft:gold_block"))
                    .toList();
            if (gold.equals(List.of(flip.gold()[i]))) {
                materialsOk++;
            } else {
                details.append("\n  ").append(STATES[i]).append(": gold expected in ").append(flip.gold()[i])
                        .append(" found in ").append(gold);
            }
        }
        out.append("\n flip ").append(flip.name()).append(": states ").append(ok).append('/').append(STATES.length)
                .append(" materials ").append(materialsOk).append('/').append(materials).append(details);
    }

    // A flip turns the row of blocks around the minimum point, so block i ends up i blocks before the target
    private static BlockPos target(Flip flip, int i) {
        return flip.name().equals("x") ? flip.target().west(i) : flip.target().east(i);
    }

    private static BlockState parse(HolderLookup<Block> blocks, String state) throws Exception {
        return BlockStateParser.parseForBlock(blocks, state, false).blockState();
    }

}

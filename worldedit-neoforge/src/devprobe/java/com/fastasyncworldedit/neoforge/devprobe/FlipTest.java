package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Consumer;

/**
 * {@code /faweprobe fliptest}: copies Create: Copycats+ blocks with a clipboard flipped along x (like //copy, //flip,
 * //paste) and reports their states next to what Minecraft's own mirror gives, and the per part material of a
 * copycat byte. Needs Create and Copycats+ in run/mods.
 */
final class FlipTest {

    private static final BlockPos SOURCE = new BlockPos(40, -50, 8);
    private static final BlockPos TARGET = new BlockPos(50, -50, 8);
    private static final String[] STATES = {
            "copycats:copycat_vertical_step[facing=north]",
            "copycats:copycat_byte[top_northeast=true]",
            "copycats:copycat_half_panel[facing=up,offset=east]",
            "copycats:copycat_vertical_stairs[facing=north,side=left]",
    };

    private FlipTest() {
    }

    static void run(ServerLevel level, Consumer<String> report) {
        BlockState[] originals = new BlockState[STATES.length];
        try {
            for (int i = 0; i < STATES.length; i++) {
                originals[i] = BlockStateParser.parseForBlock(level.holderLookup(net.minecraft.core.registries.Registries.BLOCK),
                        STATES[i], false).blockState();
                level.setBlock(SOURCE.east(i), originals[i], Block.UPDATE_CLIENTS);
                level.setBlock(TARGET.west(i), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS);
            }
            // Gold for the north east byte of the copycat byte
            BlockEntity byteEntity = level.getBlockEntity(SOURCE.east(1));
            CompoundTag tag = byteEntity.saveWithoutMetadata(level.registryAccess());
            tag.put("material_data", TagParser.parseTag(
                    "{top_northeast:{material:{Name:\"minecraft:gold_block\"},enableCT:1b}}"));
            byteEntity.loadWithComponents(tag, level.registryAccess());
            byteEntity.setChanged();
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
                ForwardExtentCopy copy = new ForwardExtentCopy(session, region, clipboard, region.getMinimumPoint());
                Operations.complete(copy);
                ClipboardHolder holder = new ClipboardHolder(clipboard);
                holder.setTransform(new AffineTransform().scale(-1, 1, 1));
                Operations.complete(holder.createPaste(session).to(NeoForgeAdapter.adapt(TARGET)).build());
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("fliptest", t);
            }
            level.getServer().execute(() -> {
                int ok = 0;
                for (int i = 0; i < STATES.length; i++) {
                    BlockState expected = originals[i].mirror(Mirror.FRONT_BACK);
                    BlockState actual = level.getBlockState(TARGET.west(i));
                    if (expected == actual) {
                        ok++;
                    } else {
                        out.append("\n  ").append(STATES[i]).append(": expected ").append(expected)
                                .append(" got ").append(actual);
                    }
                }
                out.insert("fliptest".length(), " states " + ok + "/" + STATES.length);
                BlockEntity flipped = level.getBlockEntity(TARGET.west(1));
                out.append(" byteMaterial=").append(flipped == null ? "none"
                        : flipped.saveWithoutMetadata(level.registryAccess()).getCompound("material_data").getAllKeys()
                        .stream().filter(key -> flipped.saveWithoutMetadata(level.registryAccess())
                                .getCompound("material_data").getCompound(key).getCompound("material")
                                .getString("Name").equals("minecraft:gold_block"))
                        .toList());
                report.accept(out.toString());
            });
        }, "faweprobe-fliptest");
        thread.start();
    }

}

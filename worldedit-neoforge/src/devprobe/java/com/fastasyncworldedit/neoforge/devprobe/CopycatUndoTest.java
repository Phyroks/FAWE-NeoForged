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
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * {@code /faweprobe copycatundo}: places copycats with materials, copies them, pastes them as they are, turned and
 * flipped (like //copy, //paste), undoes each paste and reports the blocks left over. Needs Create and Copycats+.
 */
final class CopycatUndoTest {

    private static final BlockPos SOURCE = new BlockPos(40, -50, 40);
    private static final String[] STATES = {
            "create:copycat_step[facing=north]",
            "create:copycat_panel[facing=up]",
            "copycats:copycat_block",
            "copycats:copycat_slab[axis=y,type=bottom]",
            "copycats:copycat_byte[top_northeast=true]",
            "copycats:copycat_vertical_step[facing=north]",
            "copycats:copycat_half_panel[facing=up,offset=east]",
            "copycats:copycat_stairs[facing=north]",
    };
    private static final int WIDTH = 8;

    private record Paste(String name, AffineTransform transform, BlockPos target) {
    }

    private static final Paste[] PASTES = {
            new Paste("as is", new AffineTransform(), new BlockPos(40, -50, 50)),
            new Paste("rotate 90", new AffineTransform().rotateY(90), new BlockPos(60, -50, 50)),
            new Paste("flip x", new AffineTransform().scale(-1, 1, 1), new BlockPos(80, -50, 50)),
            new Paste("flip y", new AffineTransform().scale(1, -1, 1), new BlockPos(100, -45, 50)),
    };

    private CopycatUndoTest() {
    }

    static void run(ServerLevel level, Consumer<String> report) {
        try {
            clear(level, SOURCE);
            for (Paste paste : PASTES) {
                clear(level, paste.target());
            }
            for (int i = 0; i < STATES.length; i++) {
                BlockPos pos = SOURCE.east(i);
                level.setBlock(pos, BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), STATES[i],
                        false).blockState(), Block.UPDATE_CLIENTS);
                BlockEntity entity = level.getBlockEntity(pos);
                if (entity == null) {
                    continue;
                }
                CompoundTag tag = entity.saveWithoutMetadata(level.registryAccess());
                tag.put("Material", TagParser.parseTag("{Name:\"minecraft:gold_block\"}"));
                tag.put("material_data", TagParser.parseTag("{"
                        + "bottom:{material:{Name:\"minecraft:gold_block\"},enableCT:1b},"
                        + "top_northeast:{material:{Name:\"minecraft:gold_block\"},enableCT:1b},"
                        + "main:{material:{Name:\"minecraft:gold_block\"},enableCT:1b}}"));
                entity.loadWithComponents(tag, level.registryAccess());
                entity.setChanged();
            }
        } catch (Throwable t) {
            report.accept("copycatundo setup error: " + t);
            DevProbe.LOGGER.error("copycatundo", t);
            return;
        }
        Thread thread = new Thread(() -> {
            StringBuilder out = new StringBuilder("copycatundo");
            List<EditSession> sessions = new ArrayList<>();
            try {
                CuboidRegion region = new CuboidRegion(NeoForgeAdapter.adapt(SOURCE),
                        NeoForgeAdapter.adapt(SOURCE.east(STATES.length - 1)));
                BlockArrayClipboard clipboard = new BlockArrayClipboard(region);
                clipboard.setOrigin(region.getMinimumPoint());
                try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                        .world(NeoForgeAdapter.adapt(level)).build()) {
                    Operations.complete(new ForwardExtentCopy(session, region, clipboard, region.getMinimumPoint()));
                }
                for (Paste paste : PASTES) {
                    EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                            .world(NeoForgeAdapter.adapt(level)).build();
                    if (paste.transform().isIdentity()) {
                        clipboard.paste(session, NeoForgeAdapter.adapt(paste.target()), true, false, false);
                    } else {
                        ClipboardHolder holder = new ClipboardHolder(clipboard);
                        holder.setTransform(paste.transform());
                        Operations.complete(holder.createPaste(session).to(NeoForgeAdapter.adapt(paste.target()))
                                .build());
                    }
                    session.close();
                    sessions.add(session);
                }
                Thread.sleep(500);
                out.append("\n pasted:");
                for (Paste paste : PASTES) {
                    out.append(' ').append(paste.name()).append('=').append(count(level, paste.target()));
                }
                for (EditSession session : sessions) {
                    try (EditSession undo = WorldEdit.getInstance().newEditSessionBuilder()
                            .world(NeoForgeAdapter.adapt(level)).build()) {
                        session.undo(undo);
                    }
                }
                Thread.sleep(500);
                out.append("\n left after undo:");
                for (Paste paste : PASTES) {
                    out.append(' ').append(paste.name()).append('=').append(count(level, paste.target()));
                }
                for (Paste paste : PASTES) {
                    out.append(level.getServer().submit(() -> leftovers(level, paste.target())).get());
                }
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("copycatundo", t);
            }
            report.accept(out.toString());
        }, "faweprobe-copycatundo");
        thread.start();
    }

    private static int count(ServerLevel level, BlockPos target) throws Exception {
        return level.getServer().submit(() -> {
            int count = 0;
            for (BlockPos pos : area(target)) {
                if (!level.getBlockState(pos).isAir()) {
                    count++;
                }
            }
            return count;
        }).get();
    }

    private static String leftovers(ServerLevel level, BlockPos target) {
        StringBuilder out = new StringBuilder();
        for (BlockPos pos : area(target)) {
            if (!level.getBlockState(pos).isAir()) {
                out.append("\n  ").append(pos.toShortString()).append(' ').append(level.getBlockState(pos))
                        .append(level.getBlockEntity(pos) == null ? " no block entity" : " with block entity");
            }
        }
        return out.toString();
    }

    private static Iterable<BlockPos> area(BlockPos target) {
        return BlockPos.betweenClosed(target.offset(-WIDTH - 1, -2, -WIDTH - 1), target.offset(WIDTH + 1, 2, WIDTH + 1));
    }

    private static void clear(ServerLevel level, BlockPos center) {
        for (BlockPos pos : area(center)) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

}

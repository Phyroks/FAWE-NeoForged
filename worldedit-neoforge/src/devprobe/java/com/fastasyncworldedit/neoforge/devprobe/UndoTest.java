package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.world.block.BlockTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.function.Consumer;

/**
 * {@code /faweprobe undotest <size>}: pastes a clipboard of glowstone (it changes the light) and stone, size x 8 x
 * size blocks, far away so most chunks are not loaded, then undoes it and counts the blocks that are left over.
 */
final class UndoTest {

    private static final BlockPos TARGET = new BlockPos(2000, 100, 2000);

    private UndoTest() {
    }

    static void run(ServerLevel level, int size, Consumer<String> report) {
        Thread thread = new Thread(() -> {
            StringBuilder out = new StringBuilder("undotest " + size);
            CuboidRegion region = new CuboidRegion(BlockVector3.ZERO, BlockVector3.at(size - 1, 7, size - 1));
            BlockArrayClipboard clipboard = new BlockArrayClipboard(region);
            clipboard.setOrigin(BlockVector3.ZERO);
            try {
                for (BlockVector3 pos : region) {
                    clipboard.setBlock(pos, ((pos.x() + pos.y() + pos.z()) % 5 == 0 ? BlockTypes.GLOWSTONE
                            : BlockTypes.STONE).getDefaultState());
                }
                EditSession paste = WorldEdit.getInstance().newEditSessionBuilder()
                        .world(NeoForgeAdapter.adapt(level)).build();
                Operations.complete(new ClipboardHolder(clipboard).createPaste(paste)
                        .to(NeoForgeAdapter.adapt(TARGET)).build());
                paste.close();
                out.append(" pasted ").append(count(level, size));
                try (EditSession undo = WorldEdit.getInstance().newEditSessionBuilder()
                        .world(NeoForgeAdapter.adapt(level)).build()) {
                    paste.undo(undo);
                }
                out.append(", left after undo ").append(count(level, size));
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("undotest", t);
            }
            report.accept(out.toString());
        }, "faweprobe-undotest");
        thread.start();
    }

    // Counts on the server thread, loading chunks as needed
    private static int count(ServerLevel level, int size) throws Exception {
        return level.getServer().submit(() -> {
            int count = 0;
            for (int x = 0; x < size; x++) {
                for (int z = 0; z < size; z++) {
                    BlockPos column = TARGET.offset(x, 0, z);
                    LevelChunk chunk = level.getChunkAt(column);
                    for (int y = 0; y < 8; y++) {
                        var state = chunk.getBlockState(column.above(y));
                        if (state.is(Blocks.STONE) || state.is(Blocks.GLOWSTONE)) {
                            count++;
                        }
                    }
                }
            }
            return count;
        }).get();
    }

}

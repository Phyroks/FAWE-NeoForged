package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.world.block.BaseBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.io.File;
import java.io.FileInputStream;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * {@code /faweprobe schemtest <file>}: pastes a schematic (like //schem load, //paste) at a fixed place and compares
 * every block of the world with the schematic afterwards; reports the counts per block type and the blocks that
 * differ.
 */
final class SchemTest {

    private static final BlockVector3 TARGET = BlockVector3.at(0, -40, 200);

    private SchemTest() {
    }

    static void run(ServerLevel level, String path, Consumer<String> report) {
        Thread thread = new Thread(() -> {
            StringBuilder out = new StringBuilder("schemtest " + path);
            try {
                File file = new File(path);
                ClipboardFormat format = ClipboardFormats.findByFile(file);
                Clipboard clipboard;
                try (ClipboardReader reader = format.getReader(new FileInputStream(file))) {
                    clipboard = reader.read();
                }
                BlockVector3 offset = TARGET.subtract(clipboard.getOrigin());
                out.append("\n format ").append(format.getName()).append(", size ")
                        .append(clipboard.getDimensions()).append(", entities ").append(clipboard.getEntities().size());
                try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                        .world(NeoForgeAdapter.adapt(level)).build()) {
                    clipboard.paste(session, TARGET, true, false, false);
                }
                Thread.sleep(2000);
                Map<String, int[]> counts = level.getServer().submit(() -> {
                    Map<String, int[]> result = new TreeMap<>();
                    int listed = 0;
                    for (BlockVector3 pos : clipboard.getRegion()) {
                        BaseBlock expected = clipboard.getFullBlock(pos);
                        String id = expected.getBlockType().id();
                        int[] count = result.computeIfAbsent(id, k -> new int[2]);
                        count[0]++;
                        BlockVector3 world = pos.add(offset);
                        BlockState actual = level.getBlockState(new BlockPos(world.x(), world.y(), world.z()));
                        if (NeoForgeAdapter.adapt(actual).equalsFuzzy(expected.toImmutableState())) {
                            continue;
                        }
                        count[1]++;
                        if (listed++ < 40) {
                            out.append("\n  ").append(world).append(" expected ").append(expected.getAsString())
                                    .append(" got ").append(actual);
                        }
                    }
                    return result;
                }).get();
                out.append("\n differ per type (differ/total):");
                counts.forEach((id, count) -> {
                    if (count[1] > 0 || id.contains("track") || id.contains("bogey")) {
                        out.append("\n  ").append(id).append(' ').append(count[1]).append('/').append(count[0]);
                    }
                });
                // Turned and flipped: count the blocks per type in the pasted area
                AffineTransform[] transforms = {new AffineTransform().rotateY(90), new AffineTransform().rotateY(180),
                        new AffineTransform().scale(-1, 1, 1), new AffineTransform().scale(1, 1, -1)};
                String[] names = {"rotate 90", "rotate 180", "flip x", "flip z"};
                for (int i = 0; i < transforms.length; i++) {
                    // Far enough apart that turned pastes do not overlap
                    BlockVector3 to = TARGET.add(800 * (i + 1), 0, 0);
                    EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                            .world(NeoForgeAdapter.adapt(level)).build();
                    ClipboardHolder holder = new ClipboardHolder(clipboard);
                    holder.setTransform(transforms[i]);
                    Operations.complete(holder.createPaste(session).to(to).build());
                    session.close();
                    Thread.sleep(1000);
                    int size = Math.max(clipboard.getDimensions().x(), clipboard.getDimensions().z()) + 2;
                    Map<String, Integer> found = level.getServer().submit(() -> {
                        Map<String, Integer> result = new TreeMap<>();
                        for (BlockPos pos : BlockPos.betweenClosed(to.x() - size, to.y() - 2, to.z() - size,
                                to.x() + size, to.y() + clipboard.getDimensions().y() + 2, to.z() + size)) {
                            String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                    .getKey(level.getBlockState(pos).getBlock()).toString();
                            if (id.contains("track") || id.contains("bogey")) {
                                result.merge(id, 1, Integer::sum);
                            }
                        }
                        return result;
                    }).get();
                    out.append("\n ").append(names[i]).append(": ").append(found);
                }
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("schemtest", t);
            }
            report.accept(out.toString());
        }, "faweprobe-schemtest");
        thread.start();
    }

}

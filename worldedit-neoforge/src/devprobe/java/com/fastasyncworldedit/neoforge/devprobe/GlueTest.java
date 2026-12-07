package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.BuiltInClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardWriter;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * {@code /faweprobe gluetest}: glues an L of three stone blocks with Create's super glue, copies it with entities
 * into a clipboard, saves and loads that as a schematic and pastes it as it is, turned and flipped. Then checks that
 * each paste has one glue entity whose box covers exactly the pasted blocks, and that //undo removes blocks and glue.
 * Needs Create in run/mods.
 */
final class GlueTest {

    private static final BlockPos SOURCE = new BlockPos(40, -50, 20);
    // The glued blocks, relative to SOURCE: an L, so a wrong turn shows
    private static final BlockPos[] BLOCKS = {new BlockPos(0, 0, 0), new BlockPos(1, 0, 0), new BlockPos(0, 1, 0)};
    private static final int AREA = 6;

    private record Paste(String name, AffineTransform transform, BlockPos target) {
    }

    private static final Paste[] PASTES = {
            new Paste("as is", new AffineTransform(), new BlockPos(40, -50, 30)),
            new Paste("rotate 90", new AffineTransform().rotateY(90), new BlockPos(50, -50, 30)),
            new Paste("flip x", new AffineTransform().scale(-1, 1, 1), new BlockPos(60, -50, 30)),
            new Paste("flip y", new AffineTransform().scale(1, -1, 1), new BlockPos(70, -45, 30)),
    };

    private GlueTest() {
    }

    static void run(ServerLevel level, Consumer<String> report) {
        try {
            clear(level, SOURCE);
            for (Paste paste : PASTES) {
                clear(level, paste.target());
            }
            for (BlockPos block : BLOCKS) {
                level.setBlock(SOURCE.offset(block), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            // Glue over x 40..42, y -50..-48, z 20..21. Like SuperGlueEntity#resetPositionToBB, the entity stands at
            // the bottom center of its box, which is saved relative to that position
            CompoundTag tag = TagParser.parseTag("{id:\"create:super_glue\",Pos:[41.0d,-50.0d,20.5d],"
                    + "From:[-1.0d,0.0d,-0.5d],To:[1.0d,2.0d,0.5d]}");
            Entity glue = EntityType.loadEntityRecursive(tag, level, e -> e);
            if (glue == null) {
                report.accept("gluetest: create:super_glue not found, is Create installed?");
                return;
            }
            level.addFreshEntity(glue);
        } catch (Throwable t) {
            report.accept("gluetest setup error: " + t);
            DevProbe.LOGGER.error("gluetest", t);
            return;
        }
        Thread thread = new Thread(() -> {
            StringBuilder out = new StringBuilder("gluetest");
            List<EditSession> sessions = new ArrayList<>();
            try {
                CuboidRegion region = new CuboidRegion(NeoForgeAdapter.adapt(SOURCE),
                        NeoForgeAdapter.adapt(SOURCE.offset(1, 1, 0)));
                BlockArrayClipboard clipboard = new BlockArrayClipboard(region);
                clipboard.setOrigin(region.getMinimumPoint());
                try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                        .world(NeoForgeAdapter.adapt(level)).build()) {
                    ForwardExtentCopy copy = new ForwardExtentCopy(session, region, clipboard, region.getMinimumPoint());
                    // Like //copy without -e: the glue belongs to the blocks and comes along anyway
                    copy.setCopyingEntities(false);
                    Operations.complete(copy);
                }
                out.append(" copied entities ").append(clipboard.getEntities().size());
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (ClipboardWriter writer = BuiltInClipboardFormat.FAST_V3.getWriter(bytes)) {
                    writer.write(clipboard);
                }
                Clipboard loaded;
                try (ClipboardReader reader = BuiltInClipboardFormat.FAST_V3.getReader(
                        new ByteArrayInputStream(bytes.toByteArray()))) {
                    loaded = reader.read();
                }
                out.append(", in schematic ").append(loaded.getEntities().size());
                for (Paste paste : PASTES) {
                    EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                            .world(NeoForgeAdapter.adapt(level)).build();
                    if (paste.transform().isIdentity()) {
                        // Like //paste without a transform and without -e
                        loaded.paste(session, NeoForgeAdapter.adapt(paste.target()), true, false, false);
                    } else {
                        ClipboardHolder holder = new ClipboardHolder(loaded);
                        holder.setTransform(paste.transform());
                        Operations.complete(holder.createPaste(session).to(NeoForgeAdapter.adapt(paste.target()))
                                .copyEntities(false).build());
                    }
                    session.close();
                    sessions.add(session);
                }
                Thread.sleep(500);
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("gluetest", t);
            }
            level.getServer().execute(() -> {
                for (Paste paste : PASTES) {
                    out.append("\n ").append(paste.name()).append(": ").append(check(level, paste.target()));
                }
                Thread undo = new Thread(() -> {
                    try {
                        for (EditSession session : sessions) {
                            try (EditSession undoSession = WorldEdit.getInstance().newEditSessionBuilder()
                                    .world(NeoForgeAdapter.adapt(level)).build()) {
                                session.undo(undoSession);
                            }
                        }
                        Thread.sleep(500);
                    } catch (Throwable t) {
                        out.append("\n undo error: ").append(t);
                        DevProbe.LOGGER.error("gluetest", t);
                    }
                    level.getServer().execute(() -> {
                        for (Paste paste : PASTES) {
                            out.append("\n after undo ").append(paste.name()).append(": ")
                                    .append(blocks(level, paste.target()).size()).append(" blocks, ")
                                    .append(glues(level, paste.target()).size()).append(" glue");
                        }
                        report.accept(out.toString());
                    });
                }, "faweprobe-gluetest-undo");
                undo.start();
            });
        }, "faweprobe-gluetest");
        thread.start();
    }

    private static String check(ServerLevel level, BlockPos target) {
        List<BlockPos> blocks = blocks(level, target);
        List<Entity> glues = glues(level, target);
        String found = blocks.size() + " blocks, glue " + glues.stream().map(e -> format(e.getBoundingBox())).toList();
        if (blocks.isEmpty() || glues.size() != 1) {
            return "FAIL " + found;
        }
        AABB expected = null;
        for (BlockPos block : blocks) {
            expected = expected == null ? new AABB(block) : expected.minmax(new AABB(block));
        }
        AABB actual = glues.get(0).getBoundingBox();
        boolean ok = Math.abs(actual.minX - expected.minX) + Math.abs(actual.minY - expected.minY)
                + Math.abs(actual.minZ - expected.minZ) + Math.abs(actual.maxX - expected.maxX)
                + Math.abs(actual.maxY - expected.maxY) + Math.abs(actual.maxZ - expected.maxZ) < 1e-6;
        return (ok ? "ok " : "FAIL expected " + format(expected) + ", ") + found;
    }

    private static List<BlockPos> blocks(ServerLevel level, BlockPos target) {
        List<BlockPos> blocks = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(target.offset(-AREA / 2, -AREA / 2, -AREA / 2),
                target.offset(AREA / 2, AREA / 2, AREA / 2))) {
            if (level.getBlockState(pos).is(Blocks.STONE)) {
                blocks.add(pos.immutable());
            }
        }
        return blocks;
    }

    private static List<Entity> glues(ServerLevel level, BlockPos target) {
        AABB area = new AABB(target).inflate(AREA);
        return level.getEntities((Entity) null, area,
                e -> EntityType.getKey(e.getType()).toString().equals("create:super_glue"));
    }

    private static void clear(ServerLevel level, BlockPos center) {
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-AREA / 2, -AREA / 2, -AREA / 2),
                center.offset(AREA / 2, AREA / 2, AREA / 2))) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        for (Entity glue : glues(level, center)) {
            glue.discard();
        }
    }

    private static String format(AABB box) {
        return String.format("(%.1f %.1f %.1f)-(%.1f %.1f %.1f)", box.minX, box.minY, box.minZ, box.maxX, box.maxY,
                box.maxZ);
    }

}

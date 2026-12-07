package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;

import java.util.function.Consumer;

/**
 * {@code /faweprobe entitycopy}: spawns a pig, copies its area with entities (like //copy -e, which reads the
 * entities of each chunk), pastes it with entities and counts the pigs at the target. Works without other mods, e.g.
 * with Moonrise only, which replaces Minecraft's entity manager.
 */
final class EntityCopyTest {

    private static final BlockPos SOURCE = new BlockPos(40, -55, 60);
    private static final BlockPos TARGET = new BlockPos(60, -55, 60);

    private EntityCopyTest() {
    }

    static void run(ServerLevel level, Consumer<String> report) {
        for (BlockPos pos : new BlockPos[]{SOURCE, TARGET}) {
            level.getEntities((Entity) null, new AABB(pos).inflate(4), e -> e.getType() == EntityType.PIG)
                    .forEach(Entity::discard);
        }
        net.minecraft.world.entity.animal.Pig pig = EntityType.PIG.create(level);
        pig.moveTo(SOURCE.getX() + 0.5, SOURCE.getY(), SOURCE.getZ() + 0.5);
        pig.setNoAi(true);
        level.addFreshEntity(pig);
        Thread thread = new Thread(() -> {
            StringBuilder out = new StringBuilder("entitycopy");
            try {
                CuboidRegion region = new CuboidRegion(NeoForgeAdapter.adapt(SOURCE.offset(-2, 0, -2)),
                        NeoForgeAdapter.adapt(SOURCE.offset(2, 2, 2)));
                BlockArrayClipboard clipboard = new BlockArrayClipboard(region);
                clipboard.setOrigin(NeoForgeAdapter.adapt(SOURCE));
                try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                        .world(NeoForgeAdapter.adapt(level)).build()) {
                    ForwardExtentCopy copy = new ForwardExtentCopy(session, region, clipboard,
                            NeoForgeAdapter.adapt(SOURCE));
                    copy.setCopyingEntities(true);
                    Operations.complete(copy);
                }
                out.append(" copied entities ").append(clipboard.getEntities().size());
                try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                        .world(NeoForgeAdapter.adapt(level)).build()) {
                    Operations.complete(new ClipboardHolder(clipboard).createPaste(session)
                            .to(NeoForgeAdapter.adapt(TARGET)).copyEntities(true).build());
                }
                Thread.sleep(500);
                int pigs = level.getServer().submit(() -> level.getEntities((Entity) null,
                        new AABB(TARGET).inflate(4), e -> e.getType() == EntityType.PIG).size()).get();
                out.append(", pigs at target ").append(pigs);
            } catch (Throwable t) {
                out.append(" error: ").append(t);
                DevProbe.LOGGER.error("entitycopy", t);
            }
            report.accept(out.toString());
        }, "faweprobe-entitycopy");
        thread.start();
    }

}

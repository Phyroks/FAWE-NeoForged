package com.fastasyncworldedit.neoforge.devprobe;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.extension.platform.Capability;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Threading test: N threads run overlapping FAWE edit sessions in one area while the server thread places and removes
 * machines there with vanilla setBlock every tick. Afterwards one FAWE edit fills the area with machines and the
 * server thread checks that every block is a machine with exactly its block entity.
 */
final class Stress {

    // 4x4 chunks, 24 layers
    static final int X0 = 30000;
    static final int Z0 = 30000;
    static final int Y0 = -60;
    static final int SIZE = 64;
    static final int HEIGHT = 24;

    private static volatile ServerLevel vanillaLevel;
    static final AtomicInteger VANILLA_SETS = new AtomicInteger();

    private Stress() {
    }

    /** Server-thread disruptor, registered on the NeoForge event bus. */
    static void onLevelTick(LevelTickEvent.Post event) {
        ServerLevel level = vanillaLevel;
        if (level == null || event.getLevel() != level) {
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 64; i++) {
            BlockPos pos = new BlockPos(X0 + random.nextInt(SIZE), Y0 + random.nextInt(HEIGHT), Z0 + random.nextInt(SIZE));
            var state = switch (random.nextInt(3)) {
                case 0 -> DevProbe.MACHINE.get().defaultBlockState();
                case 1 -> Blocks.GLASS.defaultBlockState();
                default -> Blocks.AIR.defaultBlockState();
            };
            level.setBlock(pos, state, 3);
            VANILLA_SETS.incrementAndGet();
        }
    }

    static void run(ServerLevel level, int threads, int rounds, Consumer<String> report) {
        World world = WorldEdit.getInstance().getPlatformManager().queryCapability(Capability.WORLD_EDITING).getWorlds()
                .stream().filter(w -> w.getName().equals("world")).findFirst().orElseThrow();
        BlockState[] palette = {
                BlockTypes.STONE.getDefaultState(),
                BlockTypes.DIRT.getDefaultState(),
                BlockTypes.AIR.getDefaultState(),
                BlockTypes.get("fawe_devprobe:machine").getDefaultState(),
                BlockTypes.CHEST.getDefaultState(),
        };
        AtomicInteger edits = new AtomicInteger();
        AtomicInteger changed = new AtomicInteger();
        List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
        VANILLA_SETS.set(0);
        level.getServer().execute(() -> {
            level.setChunkForced(X0 >> 4, Z0 >> 4, true);
            vanillaLevel = level;
        });

        Thread driver = new Thread(() -> {
            long t0 = System.nanoTime();
            List<Thread> workers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                Thread worker = new Thread(() -> {
                    ThreadLocalRandom random = ThreadLocalRandom.current();
                    for (int r = 0; r < rounds; r++) {
                        int x = X0 + random.nextInt(SIZE / 2);
                        int y = Y0 + random.nextInt(HEIGHT / 2);
                        int z = Z0 + random.nextInt(SIZE / 2);
                        var region = new CuboidRegion(world, BlockVector3.at(x, y, z),
                                BlockVector3.at(x + SIZE / 2 - 1, y + HEIGHT / 2 - 1, z + SIZE / 2 - 1));
                        try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder().world(world).build()) {
                            changed.addAndGet(session.setBlocks((com.sk89q.worldedit.regions.Region) region, (com.sk89q.worldedit.function.pattern.Pattern) palette[random.nextInt(palette.length)]));
                            edits.incrementAndGet();
                        } catch (Throwable e) {
                            errors.add(e);
                        }
                    }
                }, "faweprobe-stress-" + t);
                workers.add(worker);
                worker.start();
            }
            for (Thread worker : workers) {
                try {
                    worker.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            vanillaLevel = null;
            // Final pass: the whole area becomes machines in one FAWE edit, then the server thread verifies it
            var all = new CuboidRegion(world, BlockVector3.at(X0, Y0, Z0),
                    BlockVector3.at(X0 + SIZE - 1, Y0 + HEIGHT - 1, Z0 + SIZE - 1));
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder().world(world).build()) {
                session.setBlocks((com.sk89q.worldedit.regions.Region) all, (com.sk89q.worldedit.function.pattern.Pattern) palette[3]);
            } catch (Throwable e) {
                errors.add(e);
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            // FAWE applies the last chunks on the server thread; give it a few ticks before checking
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            level.getServer().execute(() -> {
                for (Throwable e : errors) {
                    DevProbe.LOGGER.error("faweprobe stress: edit failed", e);
                }
                report.accept(String.format(
                        "stress threads=%d edits=%d changed=%d vanillaSets=%d errors=%d time=%dms | %s",
                        threads, edits.get(), changed.get(), VANILLA_SETS.get(), errors.size(), ms, check(level)));
            });
        }, "faweprobe-stress");
        driver.start();
    }

    /** Server thread: every block in the area must be a machine with exactly its own, live block entity. */
    static String check(ServerLevel level) {
        int wrongBlock = 0;
        int missingEntity = 0;
        int wrongEntity = 0;
        for (int x = X0; x < X0 + SIZE; x++) {
            for (int z = Z0; z < Z0 + SIZE; z++) {
                for (int y = Y0; y < Y0 + HEIGHT; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).is(DevProbe.MACHINE.get())) {
                        wrongBlock++;
                    }
                    BlockEntity be = level.getChunkAt(pos).getBlockEntities().get(pos);
                    if (be == null) {
                        missingEntity++;
                    } else if (!(be instanceof DevProbe.MachineBlockEntity) || be.isRemoved()) {
                        wrongEntity++;
                    }
                }
            }
        }
        return String.format("check: wrongBlock=%d missingBE=%d wrongBE=%d (of %d)",
                wrongBlock, missingEntity, wrongEntity, SIZE * SIZE * HEIGHT);
    }

}

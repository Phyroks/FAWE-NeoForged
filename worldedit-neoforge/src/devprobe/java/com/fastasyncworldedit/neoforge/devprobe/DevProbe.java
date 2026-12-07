package com.fastasyncworldedit.neoforge.devprobe;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dev-only test mod: a "machine" block with a block entity that counts the vanilla callbacks FAWE has to emulate.
 * {@code /faweprobe} prints the counters, {@code /faweprobe reset} clears them,
 * {@code /faweprobe listen <pos>} counts capability invalidations at a position.
 */
@Mod("fawe_devprobe")
public final class DevProbe {

    static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    static final AtomicInteger PLACED = new AtomicInteger();
    static final AtomicInteger REMOVED = new AtomicInteger();
    static final AtomicInteger LOADED = new AtomicInteger();
    static final AtomicInteger NEIGHBOR = new AtomicInteger();
    static final AtomicInteger INVALIDATED = new AtomicInteger();

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("fawe_devprobe");
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, "fawe_devprobe");

    static final DeferredHolder<Block, MachineBlock> MACHINE = BLOCKS.register("machine",
            () -> new MachineBlock(BlockBehaviour.Properties.of().strength(1.0f)));
    static {
        // Moonrise requires its own method in every Property; a property of a mod that lacks it breaks registration
        if (!net.neoforged.fml.ModList.get().isLoaded("moonrise")) {
            BLOCKS.register("custom_properties",
                    () -> new CustomPropertyBlock(BlockBehaviour.Properties.of().strength(1.0f)));
        }
    }
    @SuppressWarnings("DataFlowIssue")
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineBlockEntity>> MACHINE_BE =
            BLOCK_ENTITIES.register("machine",
                    () -> BlockEntityType.Builder.of(MachineBlockEntity::new, MACHINE.get()).build(null));

    public DevProbe(IEventBus modBus) {
        BLOCKS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        NeoForge.EVENT_BUS.addListener(DevProbe::registerCommands);
        NeoForge.EVENT_BUS.addListener(Stress::onLevelTick);
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("faweprobe")
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                            "placed=%d removed=%d loaded=%d neighbor=%d invalidated=%d",
                            PLACED.get(), REMOVED.get(), LOADED.get(), NEIGHBOR.get(), INVALIDATED.get())), false);
                    return 1;
                })
                .then(Commands.literal("reset").executes(ctx -> {
                    PLACED.set(0);
                    REMOVED.set(0);
                    LOADED.set(0);
                    NEIGHBOR.set(0);
                    INVALIDATED.set(0);
                    ctx.getSource().sendSuccess(() -> Component.literal("reset"), false);
                    return 1;
                }))
                .then(Commands.literal("permtest").executes(ctx -> {
                    PermTest.run(ctx.getSource().getServer().overworld(), result -> LOGGER.info("faweprobe permtest {}", result));
                    return 1;
                }))
                .then(Commands.literal("permcheck").then(Commands.argument("perm",
                        com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(ctx -> {
                    String result = PermTest.check(ctx.getSource().getServer().overworld(),
                            com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "perm"));
                    ctx.getSource().sendSuccess(() -> Component.literal(result), false);
                    return 1;
                })))
                .then(Commands.literal("permop").then(Commands.argument("op",
                        com.mojang.brigadier.arguments.BoolArgumentType.bool()).executes(ctx -> {
                    PermTest.setOp(ctx.getSource().getServer().overworld(),
                            com.mojang.brigadier.arguments.BoolArgumentType.getBool(ctx, "op"));
                    ctx.getSource().sendSuccess(() -> Component.literal("ok"), false);
                    return 1;
                })))
                .then(Commands.literal("nodetector").executes(ctx -> {
                    NoDetectorTest.run(ctx.getSource().getServer().overworld(),
                            result -> LOGGER.info("faweprobe {}", result));
                    return 1;
                }))
                .then(Commands.literal("fliptest").executes(ctx -> {
                    FlipTest.run(ctx.getSource().getServer().overworld(),
                            result -> LOGGER.info("faweprobe {}", result));
                    return 1;
                }))
                .then(Commands.literal("gluetest").executes(ctx -> {
                    GlueTest.run(ctx.getSource().getServer().overworld(),
                            result -> LOGGER.info("faweprobe {}", result));
                    return 1;
                }))
                .then(Commands.literal("undotest").then(Commands.argument("size", IntegerArgumentType.integer(1, 1000))
                        .executes(ctx -> {
                            UndoTest.run(ctx.getSource().getServer().overworld(),
                                    IntegerArgumentType.getInteger(ctx, "size"),
                                    result -> LOGGER.info("faweprobe {}", result));
                            return 1;
                        })))
                .then(Commands.literal("copycatundo").executes(ctx -> {
                    CopycatUndoTest.run(ctx.getSource().getServer().overworld(),
                            result -> LOGGER.info("faweprobe {}", result));
                    return 1;
                }))
                .then(Commands.literal("schemtest").then(Commands.argument("file",
                        com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(ctx -> {
                    SchemTest.run(ctx.getSource().getServer().overworld(),
                            com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "file"),
                            result -> LOGGER.info("faweprobe {}", result));
                    return 1;
                })))
                .then(Commands.literal("entitycopy").executes(ctx -> {
                    EntityCopyTest.run(ctx.getSource().getServer().overworld(),
                            result -> LOGGER.info("faweprobe {}", result));
                    return 1;
                }))
                .then(Commands.literal("stresscheck").executes(ctx -> {
                    String result = Stress.check(ctx.getSource().getServer().overworld());
                    ctx.getSource().sendSuccess(() -> Component.literal(result), false);
                    return 1;
                }))
                .then(Commands.literal("stress")
                        .then(Commands.argument("threads", IntegerArgumentType.integer(1, 64))
                                .then(Commands.argument("rounds", IntegerArgumentType.integer(1, 10000))
                                        .executes(ctx -> {
                                            int threads = IntegerArgumentType.getInteger(ctx, "threads");
                                            int rounds = IntegerArgumentType.getInteger(ctx, "rounds");
                                            Stress.run(ctx.getSource().getServer().overworld(), threads, rounds,
                                                    result -> LOGGER.info("faweprobe {}", result));
                                            ctx.getSource().sendSuccess(() -> Component.literal("stress started"), false);
                                            return 1;
                                        }))))
                .then(Commands.literal("listen").then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(ctx -> {
                            BlockPos pos = BlockPosArgument.getBlockPos(ctx, "pos");
                            ServerLevel level = ctx.getSource().getLevel();
                            level.registerCapabilityListener(pos, () -> {
                                INVALIDATED.incrementAndGet();
                                return false; // one-shot
                            });
                            ctx.getSource().sendSuccess(() -> Component.literal("listening at " + pos), false);
                            return 1;
                        }))));
    }

    static final class MachineBlock extends Block implements EntityBlock {

        MachineBlock(Properties properties) {
            super(properties);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new MachineBlockEntity(pos, state);
        }

        @Override
        protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
            if (!oldState.is(this)) {
                PLACED.incrementAndGet();
            }
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!newState.is(this)) {
                REMOVED.incrementAndGet();
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }

        @Override
        protected void neighborChanged(
                BlockState state, Level level, BlockPos pos, Block neighborBlock, BlockPos neighborPos, boolean movedByPiston
        ) {
            NEIGHBOR.incrementAndGet();
        }

    }

    static final class MachineBlockEntity extends BlockEntity {

        MachineBlockEntity(BlockPos pos, BlockState state) {
            super(MACHINE_BE.get(), pos, state);
        }

        @Override
        public void onLoad() {
            super.onLoad();
            LOADED.incrementAndGet();
        }

    }

}

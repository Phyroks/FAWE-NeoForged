package com.fastasyncworldedit.neoforge;

import com.sk89q.worldedit.extent.transform.BlockTransformExtent;
import com.sk89q.worldedit.internal.util.LogManagerCompat;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.math.transform.Transform;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.neoforge.internal.NBTConverter;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.apache.logging.log4j.Logger;
import org.enginehub.linbus.tree.LinCompoundTag;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;

/**
 * Transforms modded blocks with their own {@code mirror}/{@code rotate} logic. FAWE's own logic only knows properties
 * by name ({@code facing}, {@code half}, ...), so it gets blocks wrong whose properties mean something else, e.g. the
 * corner a {@code facing} stands for, or per part booleans like {@code top_northeast} (Create: Copycats+).
 * <p>
 * Block entities that Create transforms when a contraption turns ({@code TransformableBlockEntity}, e.g. copycats
 * keeping a material per part) are transformed the same way, if Create is installed.
 * <p>
 * Minecraft only mirrors and rotates horizontally. Other transforms (flipping up/down, turning around the x or z axis
 * by 180 degrees) use Create's logic for blocks made to be transformed by Create ({@code TransformableBlock}), and
 * keep FAWE's own logic for all other blocks.
 */
public final class NeoForgeBlockTransformer implements BlockTransformExtent.PlatformBlockTransformer {

    private static final Logger LOGGER = LogManagerCompat.getLogger();

    private static final Mirror[] MIRRORS = Mirror.values();
    private static final Rotation[] ROTATIONS = Rotation.values();

    private final HolderLookup.Provider registries;
    @Nullable
    private final CreateTransforms create = CreateTransforms.find();
    private volatile boolean loggedNbtFailure;
    private volatile boolean loggedStateFailure;

    public NeoForgeBlockTransformer(HolderLookup.Provider registries) {
        this.registries = registries;
    }

    @Override
    public boolean handles(BlockType type) {
        // FAWE's own logic is made for vanilla blocks
        return !type.id().startsWith("minecraft:");
    }

    @Nullable
    @Override
    public BlockState transform(BlockState state, Transform transform) {
        Placement placement = Placement.of(transform);
        if (placement == null) {
            return null;
        }
        net.minecraft.world.level.block.state.BlockState minecraft = NeoForgeAdapter.adapt(state);
        if (placement.horizontal()) {
            net.minecraft.world.level.block.state.BlockState transformed =
                    minecraft.mirror(placement.mirror()).rotate(placement.rotation());
            // A block that ignores mirror/rotate gets FAWE's own logic, as before
            return transformed == minecraft ? null : NeoForgeAdapter.adapt(transformed);
        }
        if (create == null || !create.transformable(minecraft.getBlock())) {
            return null;
        }
        try {
            // Even if unchanged: e.g. a standing copycat slab stays as it is when flipped up/down, while FAWE's own
            // logic would swap its type
            return NeoForgeAdapter.adapt(create.transform(minecraft, placement));
        } catch (Throwable t) {
            if (!loggedStateFailure) {
                loggedStateFailure = true;
                LOGGER.warn("Could not transform {} with Create's logic, using FAWE's own", state.getAsString(), t);
            }
            return null;
        }
    }

    @Nullable
    @Override
    public LinCompoundTag transformNbt(
            BlockState original, BlockState transformed, LinCompoundTag tag, Transform transform
    ) {
        if (create == null) {
            return null;
        }
        Placement placement = Placement.of(transform);
        if (placement == null) {
            return null;
        }
        try {
            CompoundTag nativeTag = NBTConverter.toNative(tag);
            net.minecraft.world.level.block.state.BlockState originalState = NeoForgeAdapter.adapt(original);
            BlockEntity blockEntity = BlockEntity.loadStatic(BlockPos.ZERO, originalState, nativeTag, registries);
            if (blockEntity == null || !create.transformable(blockEntity)) {
                return null;
            }
            create.transform(blockEntity, originalState, NeoForgeAdapter.adapt(transformed), placement);
            CompoundTag result = blockEntity.saveWithoutMetadata(registries);
            for (String key : new String[]{"id", "x", "y", "z"}) {
                if (nativeTag.contains(key)) {
                    result.put(key, nativeTag.get(key));
                }
            }
            return NBTConverter.fromNative(result);
        } catch (Throwable t) {
            if (!loggedNbtFailure) {
                loggedNbtFailure = true;
                LOGGER.warn("Could not transform the block entity of {}, keeping it as it is", original.getAsString(), t);
            }
            return null;
        }
    }

    /**
     * A transform as Create describes it: a mirror followed by a rotation around one axis. Around the y axis any
     * rotation is possible, this is what Minecraft can do itself. Around the x and z axis only half turns are used:
     * together with a mirror they make a vertical flip, and their sense of direction can't be mixed up.
     */
    record Placement(Mirror mirror, Direction.Axis axis, Rotation rotation) {

        @Nullable
        static Placement of(Transform transform) {
            Vector3 origin = transform.apply(Vector3.ZERO);
            Vector3 east = direction(transform, origin, Vector3.UNIT_X);
            Vector3 up = direction(transform, origin, Vector3.UNIT_Y);
            Vector3 south = direction(transform, origin, Vector3.UNIT_Z);
            for (Mirror mirror : MIRRORS) {
                for (Rotation rotation : ROTATIONS) {
                    Placement placement = new Placement(mirror, Direction.Axis.Y, rotation);
                    if (placement.matches(east, up, south)) {
                        return mirror == Mirror.NONE && rotation == Rotation.NONE ? null : placement;
                    }
                }
            }
            for (Mirror mirror : MIRRORS) {
                for (Direction.Axis axis : new Direction.Axis[]{Direction.Axis.X, Direction.Axis.Z}) {
                    Placement placement = new Placement(mirror, axis, Rotation.CLOCKWISE_180);
                    if (placement.matches(east, up, south)) {
                        return placement;
                    }
                }
            }
            return null;
        }

        boolean horizontal() {
            return axis == Direction.Axis.Y;
        }

        private boolean matches(Vector3 east, Vector3 up, Vector3 south) {
            return matches(apply(Direction.EAST), east) && matches(apply(Direction.UP), up)
                    && matches(apply(Direction.SOUTH), south);
        }

        private Direction apply(Direction direction) {
            Direction mirrored = mirror.mirror(direction);
            if (horizontal()) {
                return rotation.rotate(mirrored);
            }
            // A half turn around the axis
            return mirrored.getAxis() == axis ? mirrored : mirrored.getOpposite();
        }

        private static Vector3 direction(Transform transform, Vector3 origin, Vector3 unit) {
            return transform.apply(unit).subtract(origin).normalize();
        }

        private static boolean matches(Direction direction, Vector3 vector) {
            return vector.equalsFuzzy(Vector3.at(direction.getStepX(), direction.getStepY(), direction.getStepZ()));
        }

    }

    /**
     * Create's {@code StructureTransform}, found by reflection: Create is optional.
     */
    private record CreateTransforms(
            Class<?> transformableBlock, Class<?> transformableBlockEntity,
            MethodHandle create, MethodHandle applyState, MethodHandle applyBlockEntity
    ) {

        @Nullable
        static CreateTransforms find() {
            try {
                Class<?> structureTransform = Class.forName("com.simibubi.create.content.contraptions.StructureTransform");
                Class<?> transformableBlock =
                        Class.forName("com.simibubi.create.api.contraption.transformable.TransformableBlock");
                Class<?> transformableBlockEntity =
                        Class.forName("com.simibubi.create.api.contraption.transformable.TransformableBlockEntity");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                MethodHandle create = lookup.findConstructor(structureTransform, MethodType.methodType(
                        void.class, BlockPos.class, Direction.Axis.class, Rotation.class, Mirror.class));
                MethodHandle applyState = lookup.findVirtual(structureTransform, "apply", MethodType.methodType(
                        net.minecraft.world.level.block.state.BlockState.class,
                        net.minecraft.world.level.block.state.BlockState.class
                ));
                MethodHandle applyBlockEntity = lookup.findVirtual(structureTransform, "apply",
                        MethodType.methodType(void.class, BlockEntity.class));
                return new CreateTransforms(
                        transformableBlock, transformableBlockEntity, create, applyState, applyBlockEntity);
            } catch (ClassNotFoundException e) {
                return null;
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.warn("Create is installed, but its StructureTransform is not as expected; "
                        + "block entities of Create blocks are not rotated or mirrored", e);
                return null;
            }
        }

        boolean transformable(Block block) {
            return transformableBlock.isInstance(block);
        }

        boolean transformable(BlockEntity blockEntity) {
            return transformableBlockEntity.isInstance(blockEntity);
        }

        net.minecraft.world.level.block.state.BlockState transform(
                net.minecraft.world.level.block.state.BlockState state, Placement placement
        ) throws Throwable {
            for (Object step : steps(placement)) {
                state = apply(step, state);
            }
            return state;
        }

        /**
         * Transforms the block entity step by step, each step seeing the state it leads to, like a block entity on
         * a contraption: some blocks un-transform that state to find where a part was.
         */
        @SuppressWarnings("deprecation")
        void transform(
                BlockEntity blockEntity, net.minecraft.world.level.block.state.BlockState original,
                net.minecraft.world.level.block.state.BlockState transformed, Placement placement
        ) throws Throwable {
            List<Object> steps = steps(placement);
            net.minecraft.world.level.block.state.BlockState state = original;
            for (int i = 0; i < steps.size(); i++) {
                state = i == steps.size() - 1 ? transformed : apply(steps.get(i), state);
                // A block may become another block on the way, e.g. a vertical copycat step turned by 90 degrees
                // is a copycat step, whose block entity this is not
                if (blockEntity.getType().isValid(state)) {
                    blockEntity.setBlockState(state);
                }
                applyBlockEntity.invoke(steps.get(i), blockEntity);
            }
        }

        private net.minecraft.world.level.block.state.BlockState apply(
                Object step, net.minecraft.world.level.block.state.BlockState state
        ) throws Throwable {
            return (net.minecraft.world.level.block.state.BlockState) applyState.invoke(step, state);
        }

        private List<Object> steps(Placement placement) throws Throwable {
            if (placement.horizontal()) {
                return List.of(create.invoke(BlockPos.ZERO, Direction.Axis.Y, placement.rotation(), placement.mirror()));
            }
            // Copycats+ takes a half turn around the x or z axis for no turn at all, so turn by 90 degrees twice
            List<Object> steps = new ArrayList<>();
            if (placement.mirror() != Mirror.NONE) {
                steps.add(create.invoke(BlockPos.ZERO, null, Rotation.NONE, placement.mirror()));
            }
            Object quarterTurn = create.invoke(BlockPos.ZERO, placement.axis(), Rotation.CLOCKWISE_90, Mirror.NONE);
            steps.add(quarterTurn);
            steps.add(quarterTurn);
            return steps;
        }

    }

}

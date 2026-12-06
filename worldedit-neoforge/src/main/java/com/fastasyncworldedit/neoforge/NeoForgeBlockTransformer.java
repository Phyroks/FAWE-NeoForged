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
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.apache.logging.log4j.Logger;
import org.enginehub.linbus.tree.LinCompoundTag;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Transforms modded blocks with their own {@code mirror}/{@code rotate} logic. FAWE's own logic only knows properties
 * by name ({@code facing}, {@code half}, ...), so it gets blocks wrong whose properties mean something else, e.g. the
 * corner a {@code facing} stands for, or per part booleans like {@code top_northeast} (Create: Copycats+).
 * <p>
 * Block entities that Create transforms when a contraption turns ({@code TransformableBlockEntity}, e.g. copycats
 * keeping a material per part) are transformed the same way, if Create is installed.
 * <p>
 * Minecraft only mirrors and rotates horizontally; other transforms (flipping up/down) keep FAWE's own logic.
 */
public final class NeoForgeBlockTransformer implements BlockTransformExtent.PlatformBlockTransformer {

    private static final Logger LOGGER = LogManagerCompat.getLogger();

    private static final Mirror[] MIRRORS = Mirror.values();
    private static final Rotation[] ROTATIONS = Rotation.values();

    private final HolderLookup.Provider registries;
    @Nullable
    private final CreateTransforms create = CreateTransforms.find();
    private volatile boolean loggedNbtFailure;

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
        Horizontal horizontal = Horizontal.of(transform);
        if (horizontal == null) {
            return null;
        }
        net.minecraft.world.level.block.state.BlockState minecraft = NeoForgeAdapter.adapt(state);
        net.minecraft.world.level.block.state.BlockState transformed =
                minecraft.mirror(horizontal.mirror()).rotate(horizontal.rotation());
        // A block that ignores mirror/rotate gets FAWE's own logic, as before
        return transformed == minecraft ? null : NeoForgeAdapter.adapt(transformed);
    }

    @Nullable
    @Override
    public LinCompoundTag transformNbt(
            BlockState original, BlockState transformed, LinCompoundTag tag, Transform transform
    ) {
        if (create == null) {
            return null;
        }
        Horizontal horizontal = Horizontal.of(transform);
        if (horizontal == null) {
            return null;
        }
        try {
            CompoundTag nativeTag = NBTConverter.toNative(tag);
            BlockEntity blockEntity = BlockEntity.loadStatic(
                    BlockPos.ZERO, NeoForgeAdapter.adapt(original), nativeTag, registries);
            if (blockEntity == null || !create.transformable(blockEntity)) {
                return null;
            }
            create.transform(blockEntity, horizontal);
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
     * A transform as Minecraft's mirror followed by a rotation around the y axis.
     */
    record Horizontal(Mirror mirror, Rotation rotation) {

        @Nullable
        static Horizontal of(Transform transform) {
            Vector3 origin = transform.apply(Vector3.ZERO);
            if (!direction(transform, origin, Vector3.UNIT_Y).equalsFuzzy(Vector3.UNIT_Y)) {
                return null;
            }
            Vector3 east = direction(transform, origin, Vector3.UNIT_X);
            Vector3 south = direction(transform, origin, Vector3.UNIT_Z);
            for (Mirror mirror : MIRRORS) {
                for (Rotation rotation : ROTATIONS) {
                    if (matches(rotation.rotate(mirror.mirror(Direction.EAST)), east)
                            && matches(rotation.rotate(mirror.mirror(Direction.SOUTH)), south)) {
                        return mirror == Mirror.NONE && rotation == Rotation.NONE ? null : new Horizontal(mirror, rotation);
                    }
                }
            }
            return null;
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
    private record CreateTransforms(Class<?> transformable, MethodHandle create, MethodHandle apply) {

        @Nullable
        static CreateTransforms find() {
            try {
                Class<?> structureTransform = Class.forName("com.simibubi.create.content.contraptions.StructureTransform");
                Class<?> transformable =
                        Class.forName("com.simibubi.create.api.contraption.transformable.TransformableBlockEntity");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                MethodHandle create = lookup.findConstructor(structureTransform, MethodType.methodType(
                        void.class, BlockPos.class, Direction.Axis.class, Rotation.class, Mirror.class));
                MethodHandle apply = lookup.findVirtual(structureTransform, "apply",
                        MethodType.methodType(void.class, BlockEntity.class));
                return new CreateTransforms(transformable, create, apply);
            } catch (ClassNotFoundException e) {
                return null;
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.warn("Create is installed, but its StructureTransform is not as expected; "
                        + "block entities of Create blocks are not rotated or mirrored", e);
                return null;
            }
        }

        boolean transformable(BlockEntity blockEntity) {
            return transformable.isInstance(blockEntity);
        }

        void transform(BlockEntity blockEntity, Horizontal horizontal) throws Throwable {
            Object structureTransform =
                    create.invoke(BlockPos.ZERO, Direction.Axis.Y, horizontal.rotation(), horizontal.mirror());
            apply.invoke(structureTransform, blockEntity);
        }

    }

}

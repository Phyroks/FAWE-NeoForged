package com.fastasyncworldedit.neoforge;

import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.function.entity.ExtentEntityCopy;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.util.concurrency.LazyReference;
import org.enginehub.linbus.tree.LinCompoundTag;
import org.enginehub.linbus.tree.LinDoubleTag;
import org.enginehub.linbus.tree.LinListTag;
import org.enginehub.linbus.tree.LinTagType;

import javax.annotation.Nullable;
import java.util.function.UnaryOperator;

/**
 * Create's super glue: an entity that glues the blocks in its box together. It belongs to these blocks, so it is
 * copied, pasted and saved in schematics with them, also without {@code -e}.
 * <p>
 * The glue stands at the bottom center of its box and stores the box relative to that position ({@code From} and
 * {@code To}). Turning or flipping it transforms both corners of the box, then the glue stands at the bottom center
 * of the new box, as Create's {@code SuperGlueEntity#resetPositionToBB} puts it.
 */
public final class SuperGlueTransformer implements ExtentEntityCopy.PlatformEntityTransformer {

    private static final String SUPER_GLUE = "create:super_glue";

    @Override
    public boolean hasBlockEntities() {
        return true;
    }

    @Override
    public boolean belongsToBlocks(BaseEntity entity) {
        return entity.getType().id().equals(SUPER_GLUE);
    }

    @Nullable
    @Override
    public ExtentEntityCopy.TransformedEntity transform(
            BaseEntity entity, Vector3 position, UnaryOperator<Vector3> toDestination
    ) {
        if (!belongsToBlocks(entity)) {
            return null;
        }
        LinCompoundTag tag = entity.getNbt();
        Vector3 from = tag == null ? null : vector(tag, "From");
        Vector3 to = tag == null ? null : vector(tag, "To");
        if (from == null || to == null) {
            return null;
        }
        Vector3 corner1 = toDestination.apply(position.add(from));
        Vector3 corner2 = toDestination.apply(position.add(to));
        Vector3 min = corner1.getMinimum(corner2);
        Vector3 max = corner1.getMaximum(corner2);
        Vector3 newPosition = Vector3.at((min.x() + max.x()) / 2, min.y(), (min.z() + max.z()) / 2);
        LinCompoundTag newTag = tag.toBuilder()
                .put("From", list(min.subtract(newPosition)))
                .put("To", list(max.subtract(newPosition)))
                .build();
        return new ExtentEntityCopy.TransformedEntity(
                new BaseEntity(entity.getType(), LazyReference.computed(newTag)), newPosition);
    }

    @Nullable
    private static Vector3 vector(LinCompoundTag tag, String key) {
        if (!(tag.value().get(key) instanceof LinListTag<?> list) || list.value().size() != 3
                || list.elementType() != LinTagType.doubleTag()) {
            return null;
        }
        LinListTag<LinDoubleTag> doubles = list.asTypeChecked(LinTagType.doubleTag());
        return Vector3.at(doubles.get(0).valueAsDouble(), doubles.get(1).valueAsDouble(), doubles.get(2).valueAsDouble());
    }

    private static LinListTag<LinDoubleTag> list(Vector3 vector) {
        return LinListTag.builder(LinTagType.doubleTag())
                .add(LinDoubleTag.of(vector.x()))
                .add(LinDoubleTag.of(vector.y()))
                .add(LinDoubleTag.of(vector.z()))
                .build();
    }

}

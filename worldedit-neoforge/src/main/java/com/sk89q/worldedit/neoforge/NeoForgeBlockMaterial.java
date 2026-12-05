/*
 * WorldEdit, a Minecraft world manipulation toolkit
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldEdit team and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.sk89q.worldedit.neoforge;

import com.fastasyncworldedit.core.nbt.FaweCompoundTag;
import com.sk89q.worldedit.neoforge.internal.NBTConverter;
import com.sk89q.worldedit.world.registry.BlockMaterial;
import com.sk89q.worldedit.world.registry.PassthroughBlockMaterial;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import net.minecraft.world.level.material.PushReaction;

import javax.annotation.Nullable;

/**
 * Forge block material that pulls as much info as possible from the Minecraft
 * Material, and passes the rest to another implementation, typically the
 * bundled block info.
 */
public class NeoForgeBlockMaterial extends PassthroughBlockMaterial {

    private final BlockState block;

    public NeoForgeBlockMaterial(BlockState block, @Nullable BlockMaterial secondary) {
        super(secondary);
        this.block = block;
    }

    @Override
    public boolean isAir() {
        return block.isAir() || super.isAir();
    }

    @Override
    public boolean isOpaque() {
        return block.canOcclude();
    }

    @SuppressWarnings("deprecation")
    @Override
    public boolean isLiquid() {
        return block.liquid();
    }

    @SuppressWarnings("deprecation")
    @Override
    public boolean isSolid() {
        return block.isSolid();
    }

    @Override
    public boolean isFragileWhenPushed() {
        return block.getPistonPushReaction() == PushReaction.DESTROY;
    }

    @Override
    public boolean isUnpushable() {
        return block.getPistonPushReaction() == PushReaction.BLOCK;
    }

    @SuppressWarnings("deprecation")
    @Override
    public boolean isMovementBlocker() {
        return block.blocksMotion();
    }

    @Override
    public boolean isBurnable() {
        return block.ignitedByLava();
    }

    @Override
    public boolean isToolRequired() {
        return !block.requiresCorrectToolForDrops();
    }

    @Override
    public boolean isReplacedDuringPlacement() {
        return block.canBeReplaced();
    }

    //FAWE start - block entities: FAWE only reads/writes NBT for materials that report a tile (see BlockState#getMaterial)
    @Override
    public boolean hasContainer() {
        return block.getBlock() instanceof EntityBlock;
    }

    @Override
    public boolean isTile() {
        return block.getBlock() instanceof EntityBlock;
    }

    private volatile FaweCompoundTag defaultTile;

    @Override
    public @Nullable FaweCompoundTag defaultTile() {
        if (!(block.getBlock() instanceof EntityBlock entityBlock)) {
            return null;
        }
        FaweCompoundTag tile = defaultTile;
        if (tile == null) {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            BlockEntity blockEntity = entityBlock.newBlockEntity(BlockPos.ZERO, block);
            if (server == null || blockEntity == null) {
                return null;
            }
            tile = FaweCompoundTag.of(NBTConverter.fromNative(blockEntity.saveWithId(server.registryAccess())));
            defaultTile = tile;
        }
        return tile;
    }
    //FAWE end

}

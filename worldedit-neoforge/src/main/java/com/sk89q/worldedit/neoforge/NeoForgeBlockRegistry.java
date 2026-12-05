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

import com.sk89q.worldedit.internal.util.LogManagerCompat;
import com.sk89q.worldedit.neoforge.internal.NeoForgeTransmogrifier;
import com.sk89q.worldedit.registry.state.Property;
import com.sk89q.worldedit.util.formatting.text.Component;
import com.sk89q.worldedit.util.formatting.text.TranslatableComponent;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import com.sk89q.worldedit.world.registry.BlockMaterial;
import com.sk89q.worldedit.world.registry.BundledBlockRegistry;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.TreeMap;

public class NeoForgeBlockRegistry extends BundledBlockRegistry {

    private final Map<net.minecraft.world.level.block.state.BlockState, NeoForgeBlockMaterial> materialMap = new HashMap<>();

    @Override
    public Component getRichName(BlockType blockType) {
        return TranslatableComponent.of(NeoForgeAdapter.adapt(blockType).getDescriptionId());
    }

    @Override
    public BlockMaterial getMaterial(BlockType blockType) {
        Block block = NeoForgeAdapter.adapt(blockType);
        if (block == null) {
            return super.getMaterial(blockType);
        }
        return materialMap.computeIfAbsent(
            block.defaultBlockState(),
            s -> new NeoForgeBlockMaterial(s, super.getMaterial(blockType))
        );
    }

    @Override
    public Map<String, ? extends Property<?>> getProperties(BlockType blockType) {
        Block block = NeoForgeAdapter.adapt(blockType);
        Map<String, Property<?>> map = new TreeMap<>();
        Collection<net.minecraft.world.level.block.state.properties.Property<?>> propertyKeys = block
            .defaultBlockState()
            .getProperties();
        for (net.minecraft.world.level.block.state.properties.Property<?> key : propertyKeys) {
            map.put(key.getName(), NeoForgeTransmogrifier.transmogToWorldEditProperty(key));
        }
        return map;
    }

    //FAWE start
    private volatile Map<String, List<Property<?>>> allProperties;

    /**
     * All blocks in their default state, e.g. {@code minecraft:oak_stairs[facing=north,...]}.
     * FAWE's BlockTypesCache builds its fixed ordinal table from this (incl. modded blocks).
     */
    @Override
    public Collection<String> values() {
        List<String> states = new ArrayList<>();
        // FAWE stores block states as char ordinals: at most 65536 states in total (a few are FAWE's reserved ids).
        // Blocks beyond that budget (in registry order, so vanilla always fits) are not registered with FAWE: parsing
        // them fails, and chunks containing them refuse to be edited (NeoForgeBlockStateIds#toOrdinalChar) instead of
        // being written as a different block.
        int budget = Character.MAX_VALUE + 1 - 16;
        int used = 0;
        List<String> excluded = new ArrayList<>();
        int excludedStates = 0;
        for (Block block : BuiltInRegistries.BLOCK) {
            int count = block.getStateDefinition().getPossibleStates().size();
            if (used + count > budget) {
                excluded.add(BuiltInRegistries.BLOCK.getKey(block).toString());
                excludedStates += count;
                continue;
            }
            used += count;
            states.add(BlockStateParser.serialize(block.defaultBlockState()));
        }
        if (!excluded.isEmpty()) {
            LogManagerCompat.getLogger().error(
                    "FAWE supports at most {} block states, the game has {}. {} blocks ({} states) cannot be edited with FAWE: {}",
                    budget, used + excludedStates, excluded.size(), excludedStates,
                    excluded.size() > 20 ? excluded.subList(0, 20) + " ..." : excluded);
        }
        return states;
    }

    /**
     * Unlike the Paper adapter (vanilla BlockStateProperties only), this walks every registered block so
     * properties defined by other mods are included.
     */
    @Override
    public Map<String, ? extends List<Property<?>>> getAllProperties() {
        Map<String, List<Property<?>>> result = allProperties;
        if (result == null) {
            synchronized (this) {
                result = allProperties;
                if (result == null) {
                    Map<String, List<Property<?>>> map = new HashMap<>();
                    for (Block block : BuiltInRegistries.BLOCK) {
                        for (var nativeProperty : block.getStateDefinition().getProperties()) {
                            Property<?> property = NeoForgeTransmogrifier.transmogToWorldEditProperty(nativeProperty);
                            List<Property<?>> list = map.computeIfAbsent(
                                property.getName().toLowerCase(Locale.ROOT), k -> new ArrayList<>());
                            if (!list.contains(property)) {
                                list.add(property);
                            }
                        }
                    }
                    map.replaceAll((k, v) -> List.copyOf(v));
                    allProperties = result = Collections.unmodifiableMap(map);
                }
            }
        }
        return result;
    }
    //FAWE end

    @Override
    public OptionalInt getInternalBlockStateId(BlockState state) {
        net.minecraft.world.level.block.state.BlockState equivalent = NeoForgeAdapter.adapt(state);
        return OptionalInt.of(Block.getId(equivalent));
    }
}

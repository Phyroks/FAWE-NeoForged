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

package com.sk89q.worldedit.neoforge.internal;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.collect.ImmutableList;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.registry.state.BooleanProperty;
import com.sk89q.worldedit.registry.state.DirectionalProperty;
import com.sk89q.worldedit.registry.state.EnumProperty;
import com.sk89q.worldedit.registry.state.IntegerProperty;
import com.sk89q.worldedit.registry.state.Property;
import com.sk89q.worldedit.util.Direction;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Raw, un-cached transformations.
 */
public class NeoForgeTransmogrifier {

    private static final LoadingCache<net.minecraft.world.level.block.state.properties.Property<?>, Property<?>> PROPERTY_CACHE = CacheBuilder.newBuilder().build(new CacheLoader<>() {
        @Override
        public Property<?> load(net.minecraft.world.level.block.state.properties.Property<?> property) throws Exception {
            if (property instanceof net.minecraft.world.level.block.state.properties.BooleanProperty) {
                return new BooleanProperty(property.getName(), ImmutableList.copyOf(((net.minecraft.world.level.block.state.properties.BooleanProperty) property).getPossibleValues()));
            }
            if (property instanceof net.minecraft.world.level.block.state.properties.IntegerProperty) {
                return new IntegerProperty(property.getName(), ImmutableList.copyOf(((net.minecraft.world.level.block.state.properties.IntegerProperty) property).getPossibleValues()));
            }
            if (property instanceof DirectionProperty) {
                return new DirectionalProperty(property.getName(), ((DirectionProperty) property).getPossibleValues().stream()
                    .map(NeoForgeAdapter::adaptEnumFacing)
                    .collect(Collectors.toList()));
            }
            if (property instanceof net.minecraft.world.level.block.state.properties.EnumProperty) {
                // Note: do not make x.getSerializedName a method reference.
                // It will cause runtime bootstrap exceptions.
                //noinspection Convert2MethodRef
                return new EnumProperty(property.getName(), ((net.minecraft.world.level.block.state.properties.EnumProperty<?>) property).getPossibleValues().stream()
                    .map(x -> x.getSerializedName())
                    .collect(Collectors.toList()));
            }
            //FAWE start - FAWE's block state table only works with its own property classes (it casts to
            // AbstractProperty), so property types of other mods become an enum of their serialized value names
            return new EnumProperty(property.getName(), property.getPossibleValues().stream()
                .map(value -> valueName(property, value))
                .collect(Collectors.toList()));
            //FAWE end
        }
    });

    //FAWE start
    /**
     * Whether values of this property are stored as their serialized name in WorldEdit, i.e. everything except boolean,
     * integer and direction properties.
     */
    private static boolean storedAsName(net.minecraft.world.level.block.state.properties.Property<?> property) {
        return !(property instanceof net.minecraft.world.level.block.state.properties.BooleanProperty)
            && !(property instanceof net.minecraft.world.level.block.state.properties.IntegerProperty)
            && !(property instanceof DirectionProperty);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static String valueName(net.minecraft.world.level.block.state.properties.Property property, Object value) {
        // Property#getName is what Minecraft writes into block state strings, so FAWE's names match /setblock syntax
        return property.getName((Comparable) value);
    }
    //FAWE end

    public static Property<?> transmogToWorldEditProperty(net.minecraft.world.level.block.state.properties.Property<?> property) {
        return PROPERTY_CACHE.getUnchecked(property);
    }

    public static Map<Property<?>, Object> transmogToWorldEditProperties(BlockType block, Map<net.minecraft.world.level.block.state.properties.Property<?>, Comparable<?>> mcProps) {
        Map<Property<?>, Object> props = new TreeMap<>(Comparator.comparing(Property::getName));
        for (Map.Entry<net.minecraft.world.level.block.state.properties.Property<?>, Comparable<?>> prop : mcProps.entrySet()) {
            Object value = prop.getValue();
            if (prop.getKey() instanceof DirectionProperty) {
                value = NeoForgeAdapter.adaptEnumFacing((net.minecraft.core.Direction) value);
            } else if (storedAsName(prop.getKey())) {
                // enum properties (getName is the serialized name) and property types of other mods
                value = valueName(prop.getKey(), value);
            }
            props.put(block.getProperty(prop.getKey().getName()), value);
        }
        return props;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static net.minecraft.world.level.block.state.BlockState transmogToMinecraftProperties(StateDefinition<Block, net.minecraft.world.level.block.state.BlockState> stateContainer, net.minecraft.world.level.block.state.BlockState newState, Map<Property<?>, Object> states) {
        for (Map.Entry<Property<?>, Object> state : states.entrySet()) {
            net.minecraft.world.level.block.state.properties.Property property = stateContainer.getProperty(state.getKey().getName());
            Comparable value = (Comparable) state.getValue();
            // we may need to adapt this value, depending on the source prop
            if (property instanceof DirectionProperty) {
                Direction dir = (Direction) value;
                value = NeoForgeAdapter.adapt(dir);
            } else if (storedAsName(property)) {
                //FAWE start - enum properties and property types of other mods are stored by name
                String name = (String) value;
                Optional<?> parsed = property.getValue(name);
                value = (Comparable) parsed
                    .orElseThrow(() -> new IllegalStateException("Property " + property.getName() + " does not contain " + name));
                //FAWE end
            }

            newState = newState.setValue(property, value);
        }
        return newState;
    }

    public static net.minecraft.world.level.block.state.BlockState transmogToMinecraft(BlockState blockState) {
        Block mcBlock = NeoForgeAdapter.adapt(blockState.getBlockType());
        net.minecraft.world.level.block.state.BlockState newState = mcBlock.defaultBlockState();
        Map<Property<?>, Object> states = blockState.getStates();
        return transmogToMinecraftProperties(mcBlock.getStateDefinition(), newState, states);
    }

    public static BlockState transmogToWorldEdit(net.minecraft.world.level.block.state.BlockState blockState) {
        BlockType blockType = NeoForgeAdapter.adapt(blockState.getBlock());
        return blockType.getState(transmogToWorldEditProperties(blockType, blockState.getValues()));
    }

    private NeoForgeTransmogrifier() {
    }
}

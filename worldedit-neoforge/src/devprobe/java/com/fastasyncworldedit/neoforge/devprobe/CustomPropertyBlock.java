package com.fastasyncworldedit.neoforge.devprobe;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Block with property types that are neither boolean, integer nor enum properties, as some mods define them.
 * FAWE has to map them without knowing the type.
 */
final class CustomPropertyBlock extends Block {

    /** Values of a non-enum class. */
    static final TierProperty TIER = new TierProperty("tier");
    /** Integer values that are not an IntegerProperty (not 0..n, so FAWE must not treat them as a range). */
    static final StepProperty STEP = new StepProperty("step");

    CustomPropertyBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(TIER, Tier.BASIC).setValue(STEP, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(TIER, STEP);
    }

    record Tier(int level, String name) implements Comparable<Tier> {

        static final Tier BASIC = new Tier(0, "basic");
        static final Tier ADVANCED = new Tier(1, "advanced");
        static final Tier ELITE = new Tier(2, "elite");

        @Override
        public int compareTo(Tier other) {
            return Integer.compare(level, other.level);
        }

    }

    static final class TierProperty extends Property<Tier> {

        private static final List<Tier> VALUES = List.of(Tier.BASIC, Tier.ADVANCED, Tier.ELITE);

        TierProperty(String name) {
            super(name, Tier.class);
        }

        @Override
        public Collection<Tier> getPossibleValues() {
            return VALUES;
        }

        @Override
        public String getName(Tier value) {
            return value.name();
        }

        @Override
        public Optional<Tier> getValue(String name) {
            return VALUES.stream().filter(t -> t.name().equals(name)).findFirst();
        }

    }

    static final class StepProperty extends Property<Integer> {

        private static final List<Integer> VALUES = List.of(0, 5, 10);

        StepProperty(String name) {
            super(name, Integer.class);
        }

        @Override
        public Collection<Integer> getPossibleValues() {
            return VALUES;
        }

        @Override
        public String getName(Integer value) {
            return value.toString();
        }

        @Override
        public Optional<Integer> getValue(String name) {
            try {
                Integer value = Integer.valueOf(name);
                return VALUES.contains(value) ? Optional.of(value) : Optional.empty();
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }

    }

}

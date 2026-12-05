package com.fastasyncworldedit.core.internal.simd;

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class SimdSupportTest {

    private static final VectorSpecies<Integer> SPECIES = IntVector.SPECIES_PREFERRED;

    // Block state ordinals are int: values beyond 65535 must survive (more than 65536 states with mods)
    @ParameterizedTest
    @ValueSource(ints = {0, 1, Short.MAX_VALUE, Short.MAX_VALUE + 1, 34825, Character.MAX_VALUE, Character.MAX_VALUE + 1,
            81520, Integer.MAX_VALUE})
    void broadcastOrdinal(int value) {
        int[] data = new int[SPECIES.length()];
        SimdSupport.broadcast(SPECIES, value).intoArray(data, 0);

        int[] expected = new int[SPECIES.length()];
        java.util.Arrays.fill(expected, value);
        assertArrayEquals(expected, data);
    }

}

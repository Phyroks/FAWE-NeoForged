package com.fastasyncworldedit.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaweVersionTest {

    private static FaweVersion parse(String version) {
        return new FaweVersion("version=" + version, "commit=abc1234", "date=26.12.05");
    }

    @Test
    void release() {
        FaweVersion version = parse("2.16.4");
        assertArrayEquals(new int[]{2, 16, 4}, version.semver);
        assertFalse(version.snapshot);
        assertEquals(0, version.build);
    }

    @Test
    void buildNumber() {
        FaweVersion version = parse("2.16.4-SNAPSHOT-123");
        assertTrue(version.snapshot);
        assertEquals(123, version.build);
        assertEquals(456, parse("2.16.4-456").build);
    }

    @Test
    void suffixThatIsNoBuildNumber() {
        FaweVersion version = parse("2.16.4-neoforge.1");
        assertArrayEquals(new int[]{2, 16, 4}, version.semver);
        assertFalse(version.snapshot);
        assertEquals(0, version.build);
        assertEquals(26, version.year);
    }

}

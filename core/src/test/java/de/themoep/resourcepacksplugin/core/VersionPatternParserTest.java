package de.themoep.resourcepacksplugin.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionPatternParserTest {

    @Test
    void rawProtocolInt() {
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("770");
        assertNotNull(r);
        assertEquals(770, r.getMin());
        assertEquals(770, r.getMax());
    }

    @Test
    void protocolRange() {
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("767-770");
        assertNotNull(r);
        assertEquals(767, r.getMin());
        assertEquals(770, r.getMax());
    }

    @Test
    void protocolRangeReversedSwapsBounds() {
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("770-767");
        assertNotNull(r);
        assertEquals(767, r.getMin());
        assertEquals(770, r.getMax());
    }

    @Test
    void exactVersionString() {
        int proto = MinecraftVersion.MINECRAFT_1_21_10.getProtocolNumber();
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("1.21.10");
        assertNotNull(r);
        assertEquals(proto, r.getMin());
        assertEquals(proto, r.getMax());
    }

    @Test
    void wildcardFamily_1_21() {
        // 1.21 family per MinecraftVersion: protocols 767..774
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("1.21.*");
        assertNotNull(r);
        assertEquals(MinecraftVersion.MINECRAFT_1_21.getProtocolNumber(), r.getMin());
        assertEquals(MinecraftVersion.MINECRAFT_1_21_11.getProtocolNumber(), r.getMax());
    }

    @Test
    void wildcardFamily_26() {
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("26.*");
        assertNotNull(r);
        assertEquals(MinecraftVersion.MINECRAFT_26_1.getProtocolNumber(), r.getMin());
        assertEquals(MinecraftVersion.MINECRAFT_26_2.getProtocolNumber(), r.getMax());
    }

    @Test
    void exactVersion_26_2() {
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("26.2");
        assertNotNull(r);
        assertEquals(776, r.getMin());
        assertEquals(776, r.getMax());
        assertEquals("26.2", MinecraftVersion.getExactVersion(776).toConfigString());
    }

    @Test
    void wildcardFamily_unknownReturnsEmpty() {
        // No 99.* entries.
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("99.*");
        assertNotNull(r);
        assertTrue(r.isEmpty());
    }

    @Test
    void versionRange_endpointsExact() {
        // "1.20-1.21" → exact endpoints: 1.20 (763) to 1.21 (767)
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("1.20-1.21");
        assertNotNull(r);
        assertEquals(MinecraftVersion.MINECRAFT_1_20.getProtocolNumber(), r.getMin());
        assertEquals(MinecraftVersion.MINECRAFT_1_21.getProtocolNumber(), r.getMax());
    }

    @Test
    void versionRange_withPatches() {
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("1.21.4-1.21.10");
        assertNotNull(r);
        assertEquals(MinecraftVersion.MINECRAFT_1_21_4.getProtocolNumber(), r.getMin());
        assertEquals(MinecraftVersion.MINECRAFT_1_21_10.getProtocolNumber(), r.getMax());
    }

    @Test
    void wildcardEndpointsInRange() {
        // "1.20.*-1.21.*" → min of 1.20 family to max of 1.21 family
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("1.20.*-1.21.*");
        assertNotNull(r);
        assertEquals(MinecraftVersion.MINECRAFT_1_20.getProtocolNumber(), r.getMin());
        assertEquals(MinecraftVersion.MINECRAFT_1_21_11.getProtocolNumber(), r.getMax());
    }

    @Test
    void whitespaceTolerated() {
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("  767 - 770  ");
        assertNotNull(r);
        assertEquals(767, r.getMin());
        assertEquals(770, r.getMax());
    }

    @Test
    void malformedReturnsNull() {
        assertNull(VersionPatternParser.parse("garbage"));
        assertNull(VersionPatternParser.parse("1.21.10-garbage"));
        assertNull(VersionPatternParser.parse(""));
        assertNull(VersionPatternParser.parse(null));
        assertNull(VersionPatternParser.parse("-"));
    }

    @Test
    void singleDashAtBoundaryNotARange() {
        // "-770" or "770-" — boundary dashes mean this isn't a valid range; resolveSingle treats it as int
        // "-770" → resolveSingle accepts (negative number), returns ProtocolRange(-770,-770).
        // That's acceptable; users shouldn't write negative protocol numbers. We only care that we don't crash.
        VersionPatternParser.ProtocolRange r = VersionPatternParser.parse("-770");
        assertNotNull(r);
        assertEquals(-770, r.getMin());
        assertEquals(-770, r.getMax());
    }
}

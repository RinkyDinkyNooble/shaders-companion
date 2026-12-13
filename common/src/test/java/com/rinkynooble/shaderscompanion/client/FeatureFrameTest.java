package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.config.ConfigSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Each frame's part of a feature with a setting, whose textures the pack reads or doesn't. */
class FeatureFrameTest {
    private int unlinks;
    private final ConfigSpec.BooleanValue setting = new ConfigSpec.Builder().define("testFeature", true);
    private final Feature feature = new Feature("Framed Feature", setting, new TextureDemand(CompanionTexture.RAIN), () -> unlinks++);

    @BeforeEach
    void start() {
        Feature.chat = line -> {
        };
        Feature.pack = () -> "a pack";
        Feature.offForAll = () -> null;
    }

    /** A frame, in which the pack reads the textures or doesn't. Whether the feature did its work. */
    private boolean frame(boolean read) {
        if (read) {
            CompanionTexture.countRequest(CompanionTexture.RAIN);
        }
        return feature.frame(feature::link);
    }

    @Test
    void aFrameWorksWhileThePackReadsIt() {
        assertFalse(frame(false));
        assertEquals("the shader pack doesn't read it", feature.off());
        assertTrue(frame(true));
        assertNull(feature.off());
        for (int i = 0; i < 30; i++) {
            assertTrue(frame(false));
        }
        assertFalse(frame(false));
        assertFalse(feature.linked());
        assertEquals(1, unlinks);
        assertFalse(frame(false));
        assertEquals(1, unlinks);
    }

    @Test
    void itsSettingTurnsAFrameOff() {
        frame(false);
        assertTrue(frame(true));
        setting.set(false);
        assertFalse(frame(true));
        assertEquals("turned off in the config (testFeature)", feature.off());
        assertEquals(1, unlinks);
        setting.set(true);
        // What the pack asked for meanwhile doesn't count
        assertFalse(frame(true));
        assertTrue(frame(true));
    }

    @Test
    void noFrameWorksWithoutAWorldOrAPack() {
        frame(false);
        assertTrue(frame(true));
        Feature.offForAll = () -> "no world loaded";
        assertFalse(frame(true));
        assertEquals("no world loaded", feature.off());
        assertEquals(1, unlinks);
        Feature.offForAll = () -> null;
        assertFalse(frame(true));
        assertTrue(frame(true));
    }

    @Test
    void aFrameAfterAnErrorWaits() {
        frame(false);
        assertTrue(frame(true));
        CompanionTexture.countRequest(CompanionTexture.RAIN);
        assertFalse(feature.frame(() -> {
            throw new IllegalStateException("a shader");
        }));
        assertEquals(1, unlinks);
        assertFalse(frame(true));
        Feature.turnedOn();
        assertTrue(frame(true));
    }
}

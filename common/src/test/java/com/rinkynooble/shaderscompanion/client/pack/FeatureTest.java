package com.rinkynooble.shaderscompanion.client.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FeatureTest {
    private final List<String> chat = new ArrayList<>();
    /** What the pack would read: set by the work, zeroed by the unlink. */
    private int magic;
    private int unlinks;
    private RuntimeException unlinkError;
    private final Feature feature = new Feature("Test Feature", () -> {
        this.unlinks++;
        if (this.unlinkError != null) {
            throw this.unlinkError;
        }
        this.magic = 0;
    });

    @BeforeEach
    void start() {
        Feature.chat = this.chat::add;
        Feature.pack = () -> "a pack";
        assertTrue(this.works());
    }

    private boolean works() {
        return this.feature.run(() -> {
            this.magic = 1;
            this.feature.link();
        });
    }

    private boolean throwsAnError() {
        return this.feature.run(() -> {
            this.magic = 2;
            throw new NoClassDefFoundError("some/mod/Shape");
        });
    }

    @Test
    void anErrorTakesTheTexturesBackAndWaits() {
        assertNull(this.feature.off());
        assertFalse(this.throwsAnError());
        assertEquals(0, this.magic);
        assertFalse(this.feature.linked());
        assertFalse(this.works());
        assertEquals(0, this.magic);
        assertTrue(this.feature.off().contains("some/mod/Shape"), this.feature.off());
    }

    @Test
    void thePlayerIsToldOnce() {
        for (int i = 0; i < Retry.TRIES; i++) {
            this.throwsAnError();
            Feature.worldUnloaded();
        }
        assertEquals(1, this.chat.size());
        assertTrue(this.chat.get(0).contains("Test Feature"));
        Feature.turnedOn();
        this.throwsAnError();
        assertEquals(2, this.chat.size());
    }

    @Test
    void anotherWorldTriesAtOnceUntilItGivesUp() {
        for (int i = 1; i < Retry.TRIES; i++) {
            this.throwsAnError();
            assertFalse(this.works());
            Feature.worldUnloaded();
            assertTrue(this.works());
            assertNull(this.feature.off());
        }
        this.throwsAnError();
        Feature.worldUnloaded();
        assertFalse(this.works());
        Feature.turnedOn();
        assertTrue(this.works());
    }

    @Test
    void aNewlyLoadedPackTriesAtOnce() {
        this.throwsAnError();
        assertFalse(this.works());
        Feature.pack = () -> "the pack with other options";
        assertTrue(this.works());
    }

    @Test
    void theWorldGoesEvenWhenNothingIsLinked() {
        this.feature.stop("turned off");
        assertEquals(1, this.unlinks);
        this.feature.stop("turned off");
        assertEquals(1, this.unlinks);
        assertEquals("turned off", this.feature.off());
        Feature.worldUnloaded();
        assertEquals(2, this.unlinks);
    }

    @Test
    void anUnlinkThatFailsIsTriedAgain() {
        this.unlinkError = new IllegalStateException("no GL");
        this.feature.stop("turned off");
        assertEquals(1, this.magic);
        assertFalse(this.feature.linked());
        this.unlinkError = null;
        this.feature.stop("turned off");
        assertEquals(0, this.magic);
        this.feature.stop("turned off");
        assertEquals(2, this.unlinks);
    }
}

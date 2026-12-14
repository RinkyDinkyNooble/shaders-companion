package com.rinkynooble.shaderscompanion.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.world.AirSources;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.junit.jupiter.api.Test;

class SuperbWarfareRotorsTest {
    @Test
    void withoutTheModsClassesThereIsNoReader() {
        assertThrows(ClassNotFoundException.class, () -> new SuperbWarfareRotors(SuperbWarfareRotorsTest.class.getClassLoader()));
    }

    @Test
    void aStandingRotorDoesNotBlowAndAFasterOneBlowsHarder() {
        assertEquals(0.0F, SuperbWarfareRotors.power(0.0F));
        assertEquals(0.0F, SuperbWarfareRotors.power(0.005F));
        assertEquals(0.5F, SuperbWarfareRotors.power(0.045F), 1.0E-5F);
        assertEquals(1.0F, SuperbWarfareRotors.power(0.12F));
    }

    @Test
    void theWindComesFromTheHubAndLeansWithTheHelicopter() {
        Matrix4d placed = new Matrix4d().translate(100, 70, -20).rotateY(Math.PI / 2).rotateX(Math.PI / 6);
        AirSources.Source level = SuperbWarfareRotors.source(new Matrix4d().translate(100, 70, -20), new Vec3(0, 2.5, -0.4), 2.25, 1.0F);
        assertEquals(new Vec3(100, 72.5, -20.4), level.at());
        assertEquals(4.5, level.radius(), 1.0E-6);
        assertEquals(8.0, level.speed(), 1.0E-6);
        Vec3 way = SuperbWarfareRotors.source(placed, new Vec3(0, 2.5, 0), 2.25, 0.5F).way();
        assertEquals(1.0, way.length(), 1.0E-6);
        assertEquals(-Math.cos(Math.PI / 6), way.y, 1.0E-6);
        assertTrue(Math.abs(way.x) > 0.49 && Math.abs(way.z) < 1.0E-6, "leans along x: " + way);
    }
}

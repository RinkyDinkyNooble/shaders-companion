package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import org.lwjgl.opengl.GL20C;

/** The programs that draw the far terrain's surfaces ({@code far_terrain.vsh} with a fragment shader) and what they all are told. */
final class FarTerrainProgram {
    private FarTerrainProgram() {
    }

    static Program compile(String vertexDefines, String fragment, String fragmentDefines) {
        return new Program("far terrain", Shaders.compile(GL20C.GL_VERTEX_SHADER, "far_terrain.vsh", FarGl.DEFINES + vertexDefines),
                Shaders.compile(GL20C.GL_FRAGMENT_SHADER, fragment, fragmentDefines));
    }

    /**
     * Puts a program in use for a frame's camera and tables.
     *
     * @param seaLevel the level's sea level: the far sea's surface lies at it
     */
    static void use(Program program, FarCamera camera, FarGpuBuffers buffers, int seaLevel) {
        program.use();
        camera.set(program);
        program.set("u_ChunkRadius", camera.chunkRadius());
        program.set("u_StateCount", buffers.stateCount);
        program.set("u_BiomeCount", buffers.biomeCount);
        program.set("u_WaterState", buffers.waterState());
        program.set("u_SeaLevel", seaLevel);
        // Level 0 is drawn out to about 2K (its parent splits nearer than that): faded out from 1.25K to 2K less a node
        double k = camera.k();
        program.set("u_PlantFade", (float) (k * 1.25), (float) Math.max(k * 1.25 + 1.0, k * 2.0 - Node.SIZE));
    }
}

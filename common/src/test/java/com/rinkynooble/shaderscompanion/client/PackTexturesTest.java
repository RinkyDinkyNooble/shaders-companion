package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** The names in API.md are what shader packs are written against: none may go missing. */
class PackTexturesTest {
    private static final String FLAT = """
            cube_albedo cube_data cube_distance cube_preview cube_info
            mirror_albedo mirror_data mirror_distance mirror_info mirror_info_2 mirror_info_3 mirror_info_4
            mirror_behind_albedo mirror_behind_data mirror_behind_distance
            far_albedo far_data far_depth far_translucent_albedo far_translucent_data far_info far_info_still far_shadow
            rain_cover lattice_info material_table fluid_table clouds_info clouds_map clouds_noise fog_info""";
    private static final String VOLUMES = """
            lattice_cells lattice_shape lattice_detail lattice_detail_distance lattice_open_a lattice_open_b
            clouds_shape clouds_detail clouds_disturb fog_map fog_near fog_flow""";

    @Test
    void everyNameHasItsTexture() {
        for (String name : FLAT.split("\\s+")) {
            assertNotNull(PackTextures.flat(name), name);
            assertNull(PackTextures.volume(name), name);
        }
        for (String name : VOLUMES.split("\\s+")) {
            assertNotNull(PackTextures.volume(name), name);
            assertNull(PackTextures.flat(name), name);
        }
        assertNull(PackTextures.flat("stone"));
    }

    @Test
    void askingForTheFlowKeepsWhatItNeeds() {
        Fog.demand.update();
        FogFlow.demand.update();
        assertEquals(0, PackTextures.volume("fog_flow").getAsInt(), "no GL work before there is one");
        assertEquals(true, Fog.demand.update() && FogFlow.demand.update());
    }
}

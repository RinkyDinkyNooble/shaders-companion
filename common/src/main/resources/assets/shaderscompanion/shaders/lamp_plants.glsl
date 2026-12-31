// Which quads of the chunk meshes a lamp's shadow map takes, for cube_terrain.vsh: goes in after its #version line with
// LAMP_PLANTS, how many ids the table has (LampPlants)

uniform int u_Plants;         // 0: every block, 1: all but plants, 2: plants alone
uniform sampler2D u_PlantIds; // 1 where a block.properties id is a plant's, 256 ids to a row

// Whether a quad stands diagonally, as the crossed planes of plants do
bool crossed(vec3 normal) {
    vec3 n = abs(normal);
    return n.y < 0.1 && n.x > 0.5 && abs(n.x - n.z) < 0.1;
}

// id: the block's in block.properties, below 0 when not listed; normal: its face's
bool leftOut(int id, vec3 normal) {
    if (u_Plants == 0) {
        return false;
    }
    bool plant = id < 0 ? crossed(normal) : id < LAMP_PLANTS && texelFetch(u_PlantIds, ivec2(id & 255, id >> 8), 0).r > 0.5;
    return plant != (u_Plants == 2);
}

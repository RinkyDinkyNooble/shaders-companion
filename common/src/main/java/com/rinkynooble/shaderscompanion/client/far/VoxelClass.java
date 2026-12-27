package com.rinkynooble.shaderscompanion.client.far;

/**
 * What a voxel counts as when the far terrain's faces are found.
 * <ul>
 * <li>{@link #AIR}: air, and decorations without collision (grass, flowers, torches: the store's THIN): never drawn,
 * hides nothing.</li>
 * <li>{@link #WATER}: water and the plants standing in it (kelp, seagrass; drawn as water): faces only against
 * air, at the voxel's own height (level 0 water is a full voxel too).</li>
 * <li>{@link #SHEER}: see-through solids with collision (leaves, glass, fences, panes) and modded liquids one sees
 * through: drawn, faces against air and water; they hide each other's faces (a canopy is a shell, as vanilla culls
 * glass against glass) but not the faces of opaque solids behind them (a trunk inside leaves, a room behind a
 * window).</li>
 * <li>{@link #SOLID}: everything else that isn't air (opaque blocks, slabs, stairs, snow layers, lava): faces against
 * air, water and see-through solids; hides everything.</li>
 * <li>{@link #FILL}: at every level, air with sky light 0 (caves, closed rooms) is solid: it hides the cave's walls and
 * draws stone-coloured faces where it meets lit air, so a cave mouth is closed rather than a hole. Seen from inside a
 * cave nothing would face the view, so a node around the chunk terrain's edge, where a cave can lead on from the chunk
 * terrain, also gets the caves' own walls ({@link NodeMesh#caves}). Dark air under a wide roof with open sides, and where
 * the light is broken in the world's data (under a highway beside land that was never lit), is air all the same
 * ({@link DarkAir}). Only in a dimension with sky
 * light and no ceiling ({@link FarNodes#caveFill}): in the Nether and the End all air is dark, so their far terrain keeps
 * its caves and open spaces at every level, the Nether's roof included (seen from below as the ceiling it is, fogged as
 * the chunk terrain's roof is).</li>
 * <li>{@link #UNKNOWN} (no data, inside a node or a whole neighbour node not stored): never drawn and hides every face,
 * at every level, so the edge of explored terrain and a node beside a missing one grow no walls into the void (they
 * would face away from anyone inside the explored area anyway). What lies above the build height counts as open sky,
 * whole nodes and the upper voxels of one that reaches past it; below the world is unknown.</li>
 * </ul>
 * A state's class is the low 3 bits of its {@link MeshClasses} entry; the other bits say how it is drawn.
 */
final class VoxelClass {
    static final int UNKNOWN = 0;
    static final int AIR = 1;
    static final int WATER = 2;
    static final int SHEER = 3;
    static final int SOLID = 4;
    static final int FILL = 5;
    static final int MASK = 7;

    // MeshClasses: the other bits
    /** A face of the state takes its biome's colour, so its palette entries keep their biome. */
    static final int TINTED = 8;
    /** Drawn in the translucent pass (water, stained glass, ice): its quads follow a range's opaque ones. */
    static final int TRANSLUCENT = 16;
    /** A plant without collision (grass, ferns, flowers, crops; class {@link #AIR}): it darkens the face it stands on. */
    static final int PLANT = 32;

    /** Per pair of classes (voxel << 3 | the voxel in front): whether the face is drawn, whether it is a seam face at a border. */
    private static final boolean[] FACE = new boolean[64];
    private static final boolean[] SEAM = new boolean[64];

    static {
        for (int self = 0; self < 8; self++) {
            for (int front = 0; front < 8; front++) {
                boolean face = switch (self) {
                    case WATER -> front == AIR;
                    case SHEER -> front == AIR || front == WATER;
                    case SOLID, FILL -> front == AIR || front == WATER || front == SHEER;
                    default -> false;
                };
                FACE[self << 3 | front] = face;
                SEAM[self << 3 | front] = draws(self) && !face && (self != WATER || front == WATER);
            }
        }
    }

    private VoxelClass() {
    }

    static boolean draws(int self) {
        return self >= WATER;
    }

    /** Whether a voxel of this class hides every face towards it. */
    static boolean hides(int self) {
        return self == SOLID || self == FILL || self == UNKNOWN;
    }

    /** Whether a voxel of this class shows a face towards a voxel of that class. */
    static boolean face(int self, int front) {
        return FACE[self << 3 | front];
    }

    /**
     * Whether a face a neighbour node's voxel hides is kept as a seam face ({@link NodeMesh}, "Border ranges"), where the
     * neighbour may be drawn at another level.
     */
    static boolean seam(int self, int front) {
        return SEAM[self << 3 | front];
    }
}

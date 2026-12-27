package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Which of a face's quads give it its colour, and a block's colour for the lattice, packed for the shader pack: top and other faces in 15 bits each, two bits of cover. */
class FaceColoursTest {
    /** The place's grass, foliage and water. */
    private static final int[] TINTS = {0x60A040, 0x208010, 0x3F76E4};

    private static int rgba(int r, int g, int b, int a) {
        return r | g << 8 | b << 16 | a << 24;
    }

    private static int packed(int r, int g, int b) {
        return five(r) | five(g) << 5 | five(b) << 10;
    }

    private static int five(int channel) {
        return (channel * 31 + 127) / 255;
    }

    private static int top(int colour) {
        return colour & 0x7FFF;
    }

    private static int sides(int colour) {
        return colour >>> 15 & 0x7FFF;
    }

    private static int cover(int colour) {
        return colour >>> 30;
    }

    private static int[] all(int rgba) {
        return new int[]{rgba, rgba, rgba, rgba, rgba, rgba};
    }

    @Test
    void aFullBlockHasItsColourEverywhere() {
        int colour = FaceColours.blockColour(all(rgba(150, 90, 70, 255)), 0, TINTS);
        assertEquals(packed(150, 90, 70), top(colour));
        assertEquals(packed(150, 90, 70), sides(colour));
        assertEquals(3, cover(colour));
    }

    @Test
    void onlyTheFacesThatTakeATintGetIt() {
        int dirt = rgba(134, 96, 67, 255);
        int grass = FaceColours.blockColour(new int[]{dirt, rgba(150, 150, 150, 255), dirt, dirt, dirt, dirt}, BlockTints.GRASS << 2, TINTS);
        assertEquals(packed(150 * 0x60 / 255, 150 * 0xA0 / 255, 150 * 0x40 / 255), top(grass));
        assertEquals(packed(134, 96, 67), sides(grass));
        int leaves = FaceColours.blockColour(all(rgba(140, 140, 140, 180)), 0b101010101010, TINTS);
        assertEquals(five(140 * 0x80 / 255), leaves >>> 5 & 31);
        assertEquals(2, cover(leaves));
    }

    @Test
    void aBlockWithoutATopShowsItsSidesThere() {
        int side = rgba(200, 30, 30, 120);
        int colour = FaceColours.blockColour(new int[]{0, 0, side, side, side, side}, 0, TINTS);
        assertEquals(sides(colour), top(colour));
        assertEquals(five(200), colour & 31);
    }

    /** Black and white in equal parts are 186, the mean of the light, not 128. */
    @Test
    void facesAreAveragedInLinearLight() {
        int white = rgba(255, 255, 255, 255);
        int black = rgba(0, 0, 0, 255);
        int colour = FaceColours.blockColour(new int[]{0, white, white, black, white, black}, 0, TINTS);
        assertEquals(five(186), colour >>> 15 & 31);
    }

    @Test
    void clearGlassCoversLittle() {
        assertEquals(1, cover(FaceColours.blockColour(all(rgba(200, 220, 230, 50)), 0, TINTS)));
    }

    /** A quad's share: its area, a colour in encoded channels and how much of it is opaque. */
    private static void add(FaceColours.Sum sum, double area, int red, int green, int blue, double alpha, int tintIndex) {
        add(sum, area, red, green, blue, alpha, tintIndex, 0);
    }

    /** The same with the light its model draws it with: block light, and sky light times 16. */
    private static void add(FaceColours.Sum sum, double area, int red, int green, int blue, double alpha, int tintIndex, int light) {
        sum.add(area, new float[]{(float) (LinearLight.linear(red) * alpha), (float) (LinearLight.linear(green) * alpha), (float) (LinearLight.linear(blue) * alpha), (float) alpha}, tintIndex, light);
    }

    @Test
    void aFaceTakesTheQuadsThatCoverMoreOfIt() {
        // A grass block's side: dirt all over, a fifth of it under tinted grass
        FaceColours.Sum dirt = new FaceColours.Sum();
        FaceColours.Sum grass = new FaceColours.Sum();
        add(dirt, 1, 134, 96, 67, 1, -1);
        add(grass, 1, 150, 150, 150, 0.2, 0);
        FaceColours.Shown side = FaceColours.Shown.of(dirt, grass, true);
        assertEquals(rgba(134, 96, 67, 255), side.rgba());
        assertEquals(-1, side.tintIndex(), "no biome's green on the dirt");

        // A hedge's top: leaves around a bit of log
        FaceColours.Sum log = new FaceColours.Sum();
        FaceColours.Sum leaves = new FaceColours.Sum();
        add(log, 0.1, 100, 80, 50, 1, -1);
        add(leaves, 0.9, 140, 140, 140, 0.8, 1);
        FaceColours.Shown top = FaceColours.Shown.of(log, leaves, true);
        assertEquals(rgba(140, 140, 140, Math.round(0.82f * 255)), top.rgba(), "the leaves' colour, as much as both cover");
        assertEquals(1, top.tintIndex());
    }

    /** A model's own light, and none for the quads that give none. */
    @Test
    void aFacesOwnLightIsTheMeanOfWhatItShows() {
        FaceColours.Sum hull = new FaceColours.Sum();
        add(hull, 1, 38, 45, 64, 1, -1, 0xFF);
        FaceColours.Shown full = FaceColours.Shown.of(hull, new FaceColours.Sum(), true);
        assertEquals(15, full.block());
        assertEquals(15, full.sky());

        // A machine's side: dark all over, a glowing picture over it that is clear but for a tenth
        FaceColours.Sum machine = new FaceColours.Sum();
        add(machine, 1, 90, 90, 90, 1, -1);
        add(machine, 1, 255, 60, 60, 0.1, -1, 0xFF);
        assertEquals(1, FaceColours.Shown.of(machine, new FaceColours.Sum(), true).block());

        // Of two kinds of quads, the light of the kind whose colour shows
        FaceColours.Sum tinted = new FaceColours.Sum();
        add(tinted, 0.2, 140, 140, 140, 1, 0, 0x0F);
        FaceColours.Sum plain = new FaceColours.Sum();
        add(plain, 0.8, 90, 90, 90, 1, -1);
        assertEquals(0, FaceColours.Shown.of(plain, tinted, true).block());
        assertEquals(0, FaceColours.Shown.of(new FaceColours.Sum(), new FaceColours.Sum(), true).block());
    }

    /** A face without quads of its own shows the whole model's average, as dense as the model is. */
    @Test
    void aFaceWithoutQuadsTakesTheWholeModels() {
        FaceColours.Sum plain = new FaceColours.Sum();
        add(plain, 2, 200, 40, 40, 0.5, -1);
        add(plain, 2, 200, 40, 40, 0.5, -1);
        assertEquals(rgba(200, 40, 40, 128), FaceColours.Shown.of(plain, new FaceColours.Sum(), false).rgba());
        assertEquals(0, FaceColours.Shown.of(new FaceColours.Sum(), new FaceColours.Sum(), false).rgba(), "nothing at all");
    }
}

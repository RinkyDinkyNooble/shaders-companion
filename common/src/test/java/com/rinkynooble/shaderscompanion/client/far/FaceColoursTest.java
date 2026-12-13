package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** A block's colour for the lattice, packed for the shader pack: top and other faces in 15 bits each, two bits of cover. */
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
}

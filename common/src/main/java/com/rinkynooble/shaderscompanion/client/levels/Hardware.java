package com.rinkynooble.shaderscompanion.client.levels;

/**
 * What the mod knows about the computer.
 *
 * @param renderer the graphics card as the driver reports it
 * @param card     its name to show, without driver versions
 * @param memoryMb the card's memory, 0 if unknown
 * @param width    the monitor's width in pixels, 0 if unknown
 * @param height   the monitor's height in pixels, 0 if unknown
 * @param gl43     whether the parts of OpenGL 4.3 that large shader packs use are there
 */
record Hardware(String renderer, String card, int memoryMb, int width, int height, boolean gl43) {
}

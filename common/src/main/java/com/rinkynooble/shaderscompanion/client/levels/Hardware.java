package com.rinkynooble.shaderscompanion.client.levels;

/**
 * What the graphics driver tells.
 *
 * @param renderer    the graphics card as the driver names it
 * @param card        its name to show, without driver versions
 * @param cores       its shader cores, 0 if the driver doesn't tell them
 * @param memoryMb    its own memory, 0 if the driver doesn't tell it
 * @param wholeMemory whether that is all of it, and not only what is free
 * @param gl43        whether the parts of OpenGL 4.3 that large shader packs use are there
 */
record Hardware(String renderer, String card, int cores, int memoryMb, boolean wholeMemory, boolean gl43) {
}

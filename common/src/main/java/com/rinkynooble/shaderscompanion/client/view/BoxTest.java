package com.rinkynooble.shaderscompanion.client.view;

/** Whether a view can see a box, with coordinates relative to this frame's camera. */
@FunctionalInterface
interface BoxTest {
    BoxTest NONE = (minX, minY, minZ, maxX, maxY, maxZ) -> false;

    boolean visible(double minX, double minY, double minZ, double maxX, double maxY, double maxZ);

    /** The same for boxes that come within this distance of the camera alone. */
    default BoxTest within(double distance) {
        return this == NONE ? this : (minX, minY, minZ, maxX, maxY, maxZ) -> {
            double x = Math.max(Math.max(minX, -maxX), 0.0);
            double y = Math.max(Math.max(minY, -maxY), 0.0);
            double z = Math.max(Math.max(minZ, -maxZ), 0.0);
            return x * x + y * y + z * z <= distance * distance && this.visible(minX, minY, minZ, maxX, maxY, maxZ);
        };
    }

    default BoxTest or(BoxTest other) {
        if (this == NONE) {
            return other;
        }
        if (other == NONE) {
            return this;
        }
        return (minX, minY, minZ, maxX, maxY, maxZ) -> this.visible(minX, minY, minZ, maxX, maxY, maxZ)
                || other.visible(minX, minY, minZ, maxX, maxY, maxZ);
    }
}

package dev.tkkr.moonbase.utility;

import java.util.function.DoubleBinaryOperator;

/** The marker's attachment point, relative to the supporting block. */
public record SeatPosition(double x, double y, double z) {
    public static SeatPosition on(String block, boolean stairs, DoubleBinaryOperator height, double outlineTop) {
        double x = 0.5;
        double z = 0.5;
        if (stairs) {
            // Each corner is either a lower tread or a raised step. Move away from the
            // raised side on each axis, including both axes for inner and outer corners.
            double nw = height.applyAsDouble(0.25, 0.25);
            double ne = height.applyAsDouble(0.75, 0.25);
            double sw = height.applyAsDouble(0.25, 0.75);
            double se = height.applyAsDouble(0.75, 0.75);
            x += 0.25 * Double.compare(nw + sw, ne + se);
            z += 0.25 * Double.compare(nw + ne, sw + se);
        }
        double surface = height.applyAsDouble(x, z);
        // Seat a click on the rim, without lifting someone using /sit inside a container.
        if (surface > 0 && (block.equals("minecraft:composter") || block.equals("minecraft:hopper")
                || block.equals("minecraft:cauldron"))) surface = outlineTop;
        return at(block, stairs, x, surface, z, outlineTop);
    }

    /** The command keeps the player's footing, even on the edge of a tread or inside a hollow block. */
    public static SeatPosition atFeet(String block, boolean stairs, double x, double feetY, double z,
                                      DoubleBinaryOperator height, double outlineTop) {
        double surface = height.applyAsDouble(x, z);
        if (Math.abs(surface - feetY) > 1.0e-6) return null;
        return at(block, stairs, x, surface, z, outlineTop);
    }

    /** A player can stand on a ledge even when the centre of their feet is past its edge. */
    public static boolean overlaps(double x, double z, double radius, double minX, double minZ, double maxX, double maxZ) {
        if (radius == 0) return minX <= x && x < maxX && minZ <= z && z < maxZ;
        return minX < x + radius - 1.0e-7 && maxX > x - radius + 1.0e-7
                && minZ < z + radius - 1.0e-7 && maxZ > z - radius + 1.0e-7;
    }

    private static SeatPosition at(String block, boolean stairs, double x, double surface, double z, double outlineTop) {
        double y = markerHeight(block, stairs, surface, outlineTop);
        return Double.isFinite(y) ? new SeatPosition(x, y, z) : null;
    }

    /** On a state change, recheck a click against the tread or rim, and /sit against its original column. */
    public boolean stillSupported(boolean clicked, String block, boolean stairs, DoubleBinaryOperator height, double outlineTop) {
        if (clicked) return equals(on(block, stairs, height, outlineTop));
        double surface = height.applyAsDouble(x, z);
        return Math.abs(y - markerHeight(block, stairs, surface, outlineTop)) < 1.0e-6;
    }

    static double markerHeight(String block, boolean stairs, double surface, double outlineTop) {
        // Fences, gates and walls have an invisible extension. Snow (even one layer)
        // and soft blocks let the player's feet sink below the visible surface.
        if (surface > 1 || block.equals("minecraft:snow") || block.equals("minecraft:mud")
                || block.equals("minecraft:soul_sand") || block.equals("minecraft:honey_block")) {
            surface = outlineTop;
        }
        if (!(surface > 0 && surface <= 1)) return Double.NaN;
        // The seated model's thighs slope down towards the feet. More of the leg
        // overhangs a lower tread, so it needs half the lift of a flat seat.
        return surface + (stairs && surface == 0.5 ? 1.0 / 32 : 1.0 / 16);
    }
}

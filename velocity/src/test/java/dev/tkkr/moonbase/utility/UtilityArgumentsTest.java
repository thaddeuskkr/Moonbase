package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.utility.UtilityCommands.Position;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UtilityArgumentsTest {
    @Test
    void safeLandingMatchesExhaustiveSearchIncludingTiesAndWorldEdges() {
        var random = new Random(42);
        for (int radius = 0; radius <= 4; radius++) {
            for (int y = -6; y <= 6; y++) {
                int origin = y;
                var safe = new ArrayList<Position>();
                for (int x = -radius; x <= radius; x++) {
                    for (int z = -radius; z <= radius; z++) {
                        for (int h = Math.max(-2, y - 3); h <= Math.min(2, y + 3); h++) {
                            if (random.nextInt(5) == 0) safe.add(new Position("world", x + .5, h, z + .5, 0, 0));
                        }
                    }
                }
                var available = new HashSet<>(safe);
                // Prefer the nearer column on a tie, then x, z and the higher landing.
                var expected = safe.stream().min(Comparator
                        .comparingDouble((Position p) -> horizontal(p) + square(p.y() - origin))
                        .thenComparingDouble(UtilityArgumentsTest::horizontal)
                        .thenComparingDouble(Position::x).thenComparingDouble(Position::z)
                        .thenComparingDouble(p -> -p.y())).orElse(null);
                assertEquals(expected, UtilityArguments.nearestSafe(0, y, 0, radius, 3, -2, 2, (x, h, z) -> {
                    assertTrue(h >= -2 && h <= 2 && Math.abs(h - origin) <= 3);
                    var spot = new Position("world", x + .5, h, z + .5, 0, 0);
                    return available.contains(spot) ? spot : null;
                }));
            }
        }
    }

    private static double horizontal(Position p) {
        return square(p.x() - .5) + square(p.z() - .5);
    }

    private static double square(double value) {
        return value * value;
    }
}

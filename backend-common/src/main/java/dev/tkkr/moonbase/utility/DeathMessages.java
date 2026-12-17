package dev.tkkr.moonbase.utility;

/** Vanilla translations safe to render with just the victim, without attacker or item arguments. */
public final class DeathMessages {
    private DeathMessages() {}

    public static String withoutAttacker(String key) {
        if (key.startsWith("death.fell.")) {
            return "death.fell.accident.generic";
        }
        String cause = key.replaceFirst("\\.item$", "").replaceFirst("\\.player$", "");
        return switch (cause) {
            case "death.attack.anvil", "death.attack.cactus", "death.attack.cramming", "death.attack.dragonBreath",
                 "death.attack.drown", "death.attack.dryout", "death.attack.explosion", "death.attack.fall",
                 "death.attack.fallingBlock", "death.attack.fallingStalactite", "death.attack.fireworks",
                 "death.attack.flyIntoWall", "death.attack.freeze", "death.attack.genericKill", "death.attack.hotFloor",
                 "death.attack.inFire", "death.attack.inWall", "death.attack.lava", "death.attack.lightningBolt",
                 "death.attack.magic", "death.attack.onFire", "death.attack.outOfWorld", "death.attack.outsideBorder",
                 "death.attack.sonic_boom", "death.attack.stalagmite", "death.attack.starve", "death.attack.sting",
                 "death.attack.sulfurCubeHot", "death.attack.sweetBerryBush", "death.attack.wither" -> cause;
            case "death.attack.indirectMagic" -> "death.attack.magic";
            default -> "death.attack.generic";
        };
    }
}

package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.utility.SeatPosition;
import dev.tkkr.moonbase.utility.UtilitySettings;
import org.bukkit.Fluid;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleBinaryOperator;
import java.util.function.Predicate;

final class PaperSeats {
    private record Seat(TextDisplay display, Block support, BlockData state, SeatPosition anchor, boolean clicked) {
        boolean anchored() {
            return display.getWorld().equals(support.getWorld()) && display.getX() == support.getX() + anchor.x()
                    && display.getY() == support.getY() + anchor.y() && display.getZ() == support.getZ() + anchor.z();
        }

        boolean supported(BlockData current, double width) {
            return current.getMaterial() == state.getMaterial() && !unsafe(support, current, clicked || anchor.y() < 1)
                    && anchor.stillSupported(clicked, current.getMaterial().getKey().toString(), current instanceof Stairs,
                            heights(support, clicked ? 0 : width / 2), outlineTop(support));
        }
    }

    private final Map<UUID, Seat> seats = new HashMap<>();
    private final Predicate<Player> combatBlocked;

    PaperSeats(Predicate<Player> combatBlocked) {
        this.combatBlocked = combatBlocked;
    }

    boolean owns(Entity entity) {
        if (!(entity instanceof TextDisplay)) return false;
        for (Seat seat : seats.values()) if (seat.display().equals(entity)) return true;
        return false;
    }

    boolean sit(Player player, Block clicked, UtilitySettings settings) {
        if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR || !player.isOnGround()
                || player.isInsideVehicle() || player.isSwimming() || player.isSleeping()) return false;
        var location = player.getLocation();
        Block support = location.clone().subtract(0, 0.01, 0).getBlock();
        SeatPosition anchor;
        BlockData state;
        if (clicked != null) {
            support = clicked;
            state = clicked.getBlockData();
            boolean stairs = state instanceof Stairs;
            String id = state.getMaterial().getKey().toString();
            if (!settings.canSitOn(id, stairs, state instanceof Slab)
                    || clicked.getLocation().add(0.5, 0.5, 0.5).distanceSquared(location) > 4
                    || unsafe(clicked, state, true)) return false;
            anchor = SeatPosition.on(id, stairs, heights(clicked, 0), outlineTop(clicked));
            if (anchor == null || combatBlocked.test(player)) return false;
        } else {
            var above = support.getRelative(0, 1, 0);
            if (above.getType() == Material.SNOW) support = above;
            else if (support.isPassable()) {
                var below = support.getRelative(0, -1, 0);
                if (below.getCollisionShape().getBoundingBoxes().stream().noneMatch(box -> box.getMaxY() > 1)) return false;
                support = below;
            }
            state = support.getBlockData();
            if (unsafe(support, state, location.getY() - support.getY() < 1)) return false;
            anchor = SeatPosition.atFeet(state.getMaterial().getKey().toString(), state instanceof Stairs,
                    location.getX() - support.getX(), location.getY() - support.getY(),
                    location.getZ() - support.getZ(), heights(support, player.getWidth() / 2), outlineTop(support));
            if (anchor == null) return false;
        }
        if (!headroom(support)) return false;
        // A dismount and a second seat request can arrive before the next cleanup tick.
        remove(player);
        for (Seat seat : seats.values()) if (seat.support().equals(support)) return false;
        var marker = support.getLocation().add(anchor.x(), anchor.y(), anchor.z());
        var display = marker.getWorld().spawn(marker, TextDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setInvisible(true);
            entity.setInvulnerable(true);
            entity.setGravity(false);
            entity.setSilent(true);
        });
        if (!display.isValid() || !display.addPassenger(player)) {
            display.remove();
            return false;
        }
        seats.put(player.getUniqueId(), new Seat(display, support, state, anchor, clicked != null));
        return true;
    }

    private static DoubleBinaryOperator heights(Block support, double radius) {
        var boxes = support.getCollisionShape().getBoundingBoxes();
        return (x, z) -> {
            double height = 0;
            for (var box : boxes) {
                if (SeatPosition.overlaps(x, z, radius, box.getMinX(), box.getMinZ(), box.getMaxX(), box.getMaxZ())) {
                    height = Math.max(height, box.getMaxY());
                }
            }
            return height;
        };
    }

    private static double outlineTop(Block support) {
        return support.getBoundingBox().getMaxY() - support.getY();
    }

    private static boolean unsafe(Block block, BlockData state, boolean requireDry) {
        if (state.getMaterial() == Material.LAVA_CAULDRON) return true;
        if (requireDry && block.getWorld().getFluidData(block.getX(), block.getY(), block.getZ()).getFluidType() != Fluid.EMPTY) {
            return true;
        }
        if (state instanceof Campfire campfire) return campfire.isLit();
        return PaperUtilities.unsafe(state.getMaterial());
    }

    private static boolean headroom(Block support) {
        for (int i = 1; i <= 2; i++) {
            var above = support.getRelative(0, i, 0);
            if (!above.getType().isAir() && (!above.isPassable() || unsafe(above, above.getBlockData(), true))) return false;
        }
        return true;
    }

    void tick() {
        if (seats.isEmpty()) return;
        seats.entrySet().removeIf(entry -> {
            var seat = entry.getValue();
            var passengers = seat.display().getPassengers();
            if (seat.display().isValid() && seat.anchored() && passengers.size() == 1 && !passengers.getFirst().isDead()
                    && entry.getKey().equals(passengers.getFirst().getUniqueId())
                    && headroom(seat.support())) {
                var current = seat.support().getBlockData();
                if (seat.state().equals(current)) return false;
                if (seat.supported(current, passengers.getFirst().getWidth())) {
                    entry.setValue(new Seat(seat.display(), seat.support(), current, seat.anchor(), seat.clicked()));
                    return false;
                }
            }
            seat.display().remove();
            return true;
        });
    }

    void remove(Player player) {
        var seat = seats.remove(player.getUniqueId());
        if (seat != null) seat.display().remove();
    }

    void close() {
        seats.values().forEach(seat -> seat.display().remove());
        seats.clear();
    }
}

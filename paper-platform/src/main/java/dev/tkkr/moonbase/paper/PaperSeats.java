package dev.tkkr.moonbase.paper;

import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

final class PaperSeats {
    private record Seat(ArmorStand stand, Block support, BlockData state) {}
    private final Map<UUID, Seat> seats = new HashMap<>();
    private final Predicate<Player> combatBlocked;

    PaperSeats(Predicate<Player> combatBlocked) {
        this.combatBlocked = combatBlocked;
    }

    boolean sit(Player player, Block clicked) {
        if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR || !player.isOnGround()
                || player.isInsideVehicle() || player.isSwimming() || player.isSleeping()) return false;
        var location = player.getLocation();
        Block support = location.clone().subtract(0, 0.01, 0).getBlock();
        if (clicked != null) {
            var shape = clicked.getBlockData();
            if (!(shape instanceof Slab slab && slab.getType() == Slab.Type.BOTTOM
                    || shape instanceof Stairs stairs && stairs.getHalf() == Bisected.Half.BOTTOM)) return false;
            var center = clicked.getLocation().add(0.5, 0.5, 0.5);
            if (center.distanceSquared(location) > 4
                    || shape instanceof Waterlogged water && water.isWaterlogged()) return false;
            if (combatBlocked.test(player)) return false;
            location = center;
            support = clicked;
        }
        if (support.isPassable() || !headroom(support)) return false;
        // A dismount and a second seat request can arrive before the next cleanup tick.
        remove(player);
        for (Seat seat : seats.values()) if (seat.support().equals(support)) return false;
        var stand = location.getWorld().spawn(location.subtract(0, 0.2, 0), ArmorStand.class, entity -> {
            entity.setPersistent(false);
            entity.setVisible(false);
            entity.setMarker(true);
            entity.setInvulnerable(true);
            entity.setGravity(false);
            entity.setSilent(true);
        });
        if (!stand.isValid() || !stand.addPassenger(player)) {
            stand.remove();
            return false;
        }
        seats.put(player.getUniqueId(), new Seat(stand, support, support.getBlockData()));
        return true;
    }

    private static boolean headroom(Block support) {
        return support.getRelative(0, 1, 0).isPassable() && support.getRelative(0, 2, 0).isPassable();
    }

    void tick() {
        if (seats.isEmpty()) return;
        seats.entrySet().removeIf(entry -> {
            var seat = entry.getValue();
            var passengers = seat.stand().getPassengers();
            if (seat.stand().isValid() && passengers.size() == 1 && !passengers.getFirst().isDead()
                    && entry.getKey().equals(passengers.getFirst().getUniqueId())
                    && seat.state().equals(seat.support().getBlockData()) && headroom(seat.support())) return false;
            seat.stand().remove();
            return true;
        });
    }

    void remove(Player player) {
        var seat = seats.remove(player.getUniqueId());
        if (seat != null) seat.stand().remove();
    }

    void close() {
        seats.values().forEach(seat -> seat.stand().remove());
        seats.clear();
    }
}

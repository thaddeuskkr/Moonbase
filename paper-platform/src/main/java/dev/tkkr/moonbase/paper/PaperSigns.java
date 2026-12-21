package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.format.SignFormatting;
import dev.tkkr.moonbase.utility.SignEditor;
import dev.tkkr.moonbase.utility.SignEditor.Target;
import io.papermc.paper.event.player.PlayerOpenSignEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.ArrayList;
import java.util.List;

final class PaperSigns implements Listener {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private final SignEditor<Player> editor;

    PaperSigns(SignEditor<Player> editor) {
        this.editor = editor;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void open(PlayerOpenSignEvent event) {
        if (event.getCause() != PlayerOpenSignEvent.Cause.INTERACT || event.getSign().isWaxed()) return;
        if (editor.open(event.getPlayer(), snapshot(event.getPlayer(), event.getSign(), event.getSide()))) {
            event.setCancelled(true);
        }
    }

    static Target target(Player player) {
        var reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (reach == null || reach.getValue() <= 0) return null;
        var hit = player.rayTraceBlocks(reach.getValue(), FluidCollisionMode.NEVER);
        if (hit == null || hit.getHitBlock() == null || !(hit.getHitBlock().getState() instanceof Sign sign)) return null;
        Block block = sign.getBlock();
        Side side = sign.getInteractableSideFor(player);
        var before = sign.getSide(side).lines();
        if (editable(player, block, side, before) == null || spawnProtected(player, block)
                || !block.getWorld().getWorldBorder().isInside(block.getLocation().add(.5, .5, .5))
                || before.stream().anyMatch(line -> !(line instanceof TextComponent) || line.clickEvent() != null)) {
            return Target.BLOCKED;
        }
        // Allow protection listeners to veto either step without using the item in hand.
        var interact = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block, hit.getHitBlockFace(),
                EquipmentSlot.HAND, hit.getHitPosition().subtract(block.getLocation().toVector()));
        interact.callEvent();
        if (interact.useInteractedBlock() == Event.Result.DENY
                || !new PlayerOpenSignEvent(player, sign, side, PlayerOpenSignEvent.Cause.PLUGIN).callEvent()
                || editable(player, block, side, before) == null) return Target.BLOCKED;
        return snapshot(player, sign, side);
    }

    private static boolean spawnProtected(Player player, Block block) {
        int radius = player.getServer().getSpawnRadius();
        if (radius <= 0 || player.isOp() || player.getServer().getOperators().isEmpty()) return false;
        var spawn = block.getWorld().getSpawnLocation();
        return Math.max(Math.abs(spawn.getBlockX() - block.getX()), Math.abs(spawn.getBlockZ() - block.getZ())) <= radius;
    }

    private static Target snapshot(Player player, Sign sign, Side side) {
        Block block = sign.getBlock();
        var before = List.copyOf(sign.getSide(side).lines());
        return new Target(before.stream().map(PLAIN::serialize).toList(), i -> SignFormatting.spans(before.get(i)),
                lines -> save(player, block, side, before, lines));
    }

    private static Sign editable(Player player, Block block, Side side, List<Component> before) {
        if (player.getWorld() != block.getWorld() || player.getLocation().distanceSquared(block.getLocation().add(.5, .5, .5)) > 36
                || player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SURVIVAL
                || !(block.getState() instanceof Sign sign) || sign.isWaxed() || sign.getAllowedEditorUniqueId() != null
                || !sign.getSide(side).lines().equals(before)) return null;
        return sign;
    }

    private static boolean save(Player player, Block block, Side side, List<Component> before, List<String> lines) {
        if (editable(player, block, side, before) == null) return false;
        List<Component> proposed = new ArrayList<>();
        lines.forEach(line -> proposed.add(Component.text(line)));
        var change = new SignChangeEvent(block, player, proposed, side);
        if (!change.callEvent()) return false;
        Sign sign = editable(player, block, side, before);
        if (sign == null) return false;
        for (int i = 0; i < 4; i++) {
            sign.getSide(side).line(i, java.util.Objects.requireNonNullElse(change.line(i), Component.empty()));
        }
        return sign.update(false, false);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void change(SignChangeEvent event) {
        if (!(event.getBlock().getState() instanceof Sign sign) || sign.isWaxed()) return;
        var format = editor.formatting(event.getPlayer());
        var side = sign.getSide(event.getSide());
        for (int i = 0; i < 4; i++) {
            if (!(event.line(i) instanceof TextComponent line) || !line.children().isEmpty()) continue;
            String input = line.content();
            // The client sends plain strings for all four lines, even when only one changed.
            Component old = side.line(i);
            if (input.equals(PLAIN.serialize(old))) {
                event.line(i, old);
            } else if (input.contains("&") || input.contains("<")) {
                var rendered = format.render(input);
                if (!rendered.equals(Component.text(input))) event.line(i, rendered);
            }
        }
    }
}

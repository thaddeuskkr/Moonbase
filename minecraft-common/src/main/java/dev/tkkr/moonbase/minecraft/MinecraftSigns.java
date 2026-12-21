package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.format.SignFormatting;
import dev.tkkr.moonbase.utility.SignEditor.Target;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

public final class MinecraftSigns {
    private MinecraftSigns() {}

    static Target target(ServerPlayer player, BiPredicate<ServerPlayer, BlockHitResult> mayUseBlock) {
        var level = player.level();
        var eye = player.getEyePosition();
        var hit = level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(player.blockInteractionRange())),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        var pos = hit.getBlockPos();
        if (hit.getType() != HitResult.Type.BLOCK || !(level.getBlockEntity(pos) instanceof SignBlockEntity sign)) return null;
        if (!player.mayBuild() || player.isSpectator() || sign.isWaxed() || sign.getPlayerWhoMayEdit() != null
                || level.getServer().isUnderSpawnProtection(level, pos, player) || !level.mayInteract(player, pos)
                || !mayUseBlock.test(player, hit) || sign.isRemoved() || sign.isWaxed() || sign.getPlayerWhoMayEdit() != null) {
            return Target.BLOCKED;
        }
        return MinecraftSignSide.facing(player, sign);
    }

    public static boolean open(ServerPlayer player, SignBlockEntity sign, Target target) {
        var editor = MinecraftUtilities.signs();
        if (editor == null || sign.isWaxed() || !player.getUUID().equals(sign.getPlayerWhoMayEdit())
                || !editor.open(player, target)) return false;
        // A dismissed dialog must not leave the sign locked.
        sign.setAllowedPlayerEditor(null);
        return true;
    }

    static Target snapshot(ServerPlayer player, SignBlockEntity sign, List<Component> lines,
                           BooleanSupplier unchanged, Function<List<String>, ServerboundSignUpdatePacket> packet) {
        if (lines.stream().anyMatch(line -> !(line.getContents() instanceof PlainTextContents)
                || line.getStyle().getClickEvent() != null)) return Target.BLOCKED;
        return new Target(lines.stream().map(Component::getString).toList(), i -> spans(lines.get(i)), values -> {
            if (sign.isRemoved() || sign.getLevel() != player.level() || sign.isWaxed() || !player.mayBuild()
                    || !player.isWithinBlockInteractionRange(sign.getBlockPos(), 1.0)
                    || sign.getPlayerWhoMayEdit() != null || !unchanged.getAsBoolean()) return false;
            // Use the normal packet handler for the server text filter and vanilla edit checks.
            sign.setAllowedPlayerEditor(player.getUUID());
            player.connection.handleSignUpdate(packet.apply(values));
            return true;
        });
    }

    private static List<SignFormatting.Span> spans(Component line) {
        var spans = new ArrayList<SignFormatting.Span>();
        collect(line, Style.EMPTY, spans);
        return spans;
    }

    private static void collect(Component line, Style parent, List<SignFormatting.Span> spans) {
        Style style = line.getStyle().applyTo(parent);
        if (line.getContents() instanceof PlainTextContents text && !text.text().isEmpty()) {
            spans.add(new SignFormatting.Span(text.text(), style.getColor() == null ? null : style.getColor().getValue(),
                    style.isBold(), style.isItalic(), style.isUnderlined(), style.isStrikethrough(), style.isObfuscated()));
        }
        for (Component child : line.getSiblings()) collect(child, style, spans);
    }

    public static Component line(SignFormatting format, Component previous, Component submitted) {
        String text = submitted.getString();
        if (previous.getString().equals(text)) return previous;
        if (!text.contains("&") && !text.contains("<")) return submitted;
        var spans = format.spans(text);
        if (spans.size() == 1 && spans.getFirst().text().equals(text)) return submitted;
        var result = Component.empty();
        for (var span : spans) {
            Style style = Style.EMPTY;
            if (span.color() != null) style = style.withColor(span.color());
            if (span.bold()) style = style.withBold(true);
            if (span.italic()) style = style.withItalic(true);
            if (span.underline()) style = style.withUnderlined(true);
            if (span.strike()) style = style.withStrikethrough(true);
            if (span.obfuscated()) style = style.withObfuscated(true);
            result.append(Component.literal(span.text()).setStyle(style));
        }
        return result;
    }
}

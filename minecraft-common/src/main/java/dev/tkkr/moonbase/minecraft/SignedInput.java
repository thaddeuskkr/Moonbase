package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.link.SignedCommands;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public final class SignedInput {
    private static final SignedCommands BRIDGE = BackendLink.configured() ? new SignedCommands() : null;
    private static final BackendActions ACTIONS = BRIDGE == null ? null
            : new BackendActions(LinkAuthentication.secret(System.getenv("MOONBASE_LINK_SECRET")), new MoonbaseLog(
                    org.slf4j.LoggerFactory.getLogger("Moonbase")::info, org.slf4j.LoggerFactory.getLogger("Moonbase")::warn));

    private SignedInput() {
    }

    public static byte[] action(ServerPlayer player, byte[] frame) {
        return ACTIONS == null ? null : ACTIONS.executeWithReply(player.getUUID(), frame,
                (type, value) -> type == BackendActions.Type.SIGNED_INPUT
                        ? (BRIDGE.arm(player.getUUID(), value) ? "" : null) : MinecraftUtilities.action(player, type, value));
    }

    static byte[] death(ServerPlayer victim, String text) {
        return ACTIONS.death(victim.getUUID(), text);
    }

    public static void disconnect(UUID actor) {
        if (BRIDGE != null) {
            BRIDGE.forget(actor);
        }
    }

    public static boolean apply(ServerPlayer player, String original) {
        if (BRIDGE == null) {
            return false;
        }
        var decision = BRIDGE.take(player.getUUID(), original);
        if (decision == null) {
            return false;
        }
        if (decision.replacement() != null) {
            MinecraftUtilities.runAsTyped(player, decision.replacement());
        }
        return true;
    }
}

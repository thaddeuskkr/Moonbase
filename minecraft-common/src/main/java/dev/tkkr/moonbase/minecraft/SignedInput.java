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

    static byte[] advancement(ServerPlayer player, String text) {
        return ACTIONS.advancement(player.getUUID(), text);
    }

    static byte[] dialogClick(ServerPlayer player, String action) {
        return ACTIONS.encode(player.getUUID(), new BackendActions.Action(BackendActions.Type.DIALOG_CLICK, action));
    }

    static byte[] unsafeLanding(ServerPlayer player, String code) {
        return ACTIONS.encode(player.getUUID(), new BackendActions.Action(BackendActions.Type.UNSAFE_LANDING, code));
    }

    static byte[] powerTool(ServerPlayer player, String item) {
        return ACTIONS.encode(player.getUUID(), new BackendActions.Action(BackendActions.Type.POWERTOOL_USE, item));
    }

    static byte[] presence(ServerPlayer player, dev.tkkr.moonbase.utility.PlayerStats.Sample sample) {
        return ACTIONS.encode(player.getUUID(), new BackendActions.Action(BackendActions.Type.PRESENCE, sample.encode()));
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

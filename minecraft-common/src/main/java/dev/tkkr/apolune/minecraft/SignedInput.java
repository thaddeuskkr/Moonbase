package dev.tkkr.apolune.minecraft;

import dev.tkkr.apolune.link.ApoluneLog;
import dev.tkkr.apolune.link.BackendActions;
import dev.tkkr.apolune.link.BackendLink;
import dev.tkkr.apolune.link.LinkAuthentication;
import dev.tkkr.apolune.link.SignedCommands;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public final class SignedInput {
    private static final SignedCommands BRIDGE = BackendLink.configured() ? new SignedCommands() : null;
    private static final BackendActions ACTIONS = BRIDGE == null ? null
            : new BackendActions(LinkAuthentication.secret(System.getenv("APOLUNE_LINK_SECRET")), new ApoluneLog(
                    org.slf4j.LoggerFactory.getLogger("Apolune")::info, org.slf4j.LoggerFactory.getLogger("Apolune")::warn));

    private SignedInput() {
    }

    public static byte[] action(ServerPlayer player, byte[] frame) {
        return ACTIONS == null ? null : ACTIONS.executeWithReply(player.getUUID(), frame,
                (type, value) -> type == BackendActions.Type.SIGNED_INPUT
                        ? (BRIDGE.arm(player.getUUID(), value) ? "" : null) : MinecraftUtilities.action(player, type, value));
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
            player.level().getServer().getCommands()
                    .performPrefixedCommand(player.createCommandSourceStack(), decision.replacement());
        }
        return true;
    }
}

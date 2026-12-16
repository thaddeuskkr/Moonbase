package dev.tkkr.moonbase.velocity.integration;

import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import su.plo.slib.api.event.player.McPlayerVisibilityCheckEvent;

/**
 * Answers Plasmo Voice's proxy visibility checks, made through its bundled mc-slib library, from Moonbase vanish.
 * On the proxy these decide which players proxy addons such as pv-addon-groups accept as command targets. The voice
 * player list and proximity audio come from the backend, where Moonbase's mod-loader hook answers the same check.
 */
public final class PlasmoVoiceVanishIntegration {
    private PlasmoVoiceVanishIntegration() {
    }

    public static Runnable register(NetworkUtilities utilities) {
        McPlayerVisibilityCheckEvent.Callback check = (viewer, target) ->
                viewer.getInstance() instanceof Player seer && target.getInstance() instanceof Player seen
                        && !utilities.canSee(seer, seen);
        McPlayerVisibilityCheckEvent.INSTANCE.registerListener(check);
        return () -> McPlayerVisibilityCheckEvent.INSTANCE.unregisterListener(check);
    }
}

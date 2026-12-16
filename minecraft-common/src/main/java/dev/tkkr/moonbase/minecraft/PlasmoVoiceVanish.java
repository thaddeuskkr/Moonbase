package dev.tkkr.moonbase.minecraft;

import net.minecraft.server.level.ServerPlayer;
import su.plo.slib.api.event.player.McPlayerVisibilityChangedEvent;
import su.plo.slib.api.event.player.McPlayerVisibilityCheckEvent;
import su.plo.slib.api.server.McServerLib;

/**
 * Reports Moonbase vanish to Plasmo Voice through the visibility events of its bundled mc-slib library. Plasmo Voice
 * then leaves a vanished player out of the voice player list and proximity audio of players who cannot see them.
 * Its broadcast sources, which pv-addon-groups uses, do not check visibility, so group voice keeps working.
 */
final class PlasmoVoiceVanish {
    private static final String CHECK_EVENT = "su.plo.slib.api.event.player.McPlayerVisibilityCheckEvent";
    /** mc-slib's mod-loader server, a Kotlin object that Plasmo Voice ships without relocating. */
    private static final String SERVER_LIB = "su.plo.slib.mod.ModServerLib";
    private static Hook hook;

    private PlasmoVoiceVanish() {
    }

    /** Registers the visibility check when Plasmo Voice's mc-slib is loaded. */
    static void start(org.slf4j.Logger logger) {
        if (hook != null) {
            return;
        }
        try {
            Class.forName(CHECK_EVENT, false, PlasmoVoiceVanish.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError absent) {
            return;
        }
        try {
            hook = new Hook();
            logger.info("Moonbase vanish now hides players from Plasmo Voice");
        } catch (RuntimeException | LinkageError unavailable) {
            logger.warn("Moonbase could not report vanish to Plasmo Voice", unavailable);
        }
    }

    static void stop() {
        if (hook != null) {
            hook.close();
            hook = null;
        }
    }

    /**
     * Tells Plasmo Voice that who can see {@code player} changed, so it removes them from the voice lists of players
     * who can no longer see them, or adds them back.
     */
    static void changed(ServerPlayer player, boolean hidden) {
        if (hook != null) {
            try {
                hook.changed(player, hidden);
            } catch (RuntimeException | LinkageError ignored) {
                // Plasmo Voice rechecks visibility when it next builds a player list.
            }
        }
    }

    private static final class Hook {
        private final McPlayerVisibilityCheckEvent.Callback check = (viewer, target) ->
                viewer.getInstance() instanceof ServerPlayer seer && target.getInstance() instanceof ServerPlayer seen
                        && !MinecraftVanish.canSee(seer, seen);

        Hook() {
            McPlayerVisibilityCheckEvent.INSTANCE.registerListener(check);
        }

        void changed(ServerPlayer player, boolean hidden) {
            McServerLib server;
            try {
                server = (McServerLib) Class.forName(SERVER_LIB).getField("INSTANCE").get(null);
            } catch (ReflectiveOperationException unavailable) {
                return;
            }
            McPlayerVisibilityChangedEvent.INSTANCE.getInvoker()
                    .onVisibilityChanged(server.getPlayerByInstance(player), hidden);
        }

        void close() {
            McPlayerVisibilityCheckEvent.INSTANCE.unregisterListener(check);
        }
    }
}

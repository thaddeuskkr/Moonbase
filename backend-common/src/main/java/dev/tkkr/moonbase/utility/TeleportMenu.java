package dev.tkkr.moonbase.utility;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static dev.tkkr.moonbase.utility.DialogPage.UI;

/** Rebuild the permitted directions on selection and submission. Names are only for display. */
public record TeleportMenu(SettingsPanel.Controls controls, String title) {
    public record Target(UUID id, String name, boolean visit, boolean summon) {}

    private static final String ROOT = UI + "teleport";

    static boolean finishes(List<String> args) {
        return args.size() == 5 && args.get(0).equals("ui") && args.get(1).equals("teleport")
                && List.of("visit", "confirm", "summon").contains(args.get(2));
    }

    CompletionStage<Void> open(String[] args) {
        boolean visit = controls.available("tpa");
        boolean summon = controls.available("tpahere");
        if (args.length <= 1) {
            String number = args.length == 0 ? "1" : args[0];
            if (!DialogActions.pageNumber(number)) return unavailable();
            return list(number, visit, summon);
        }
        if (args.length != 3 || !DialogActions.pageNumber(args[2])) return unavailable();
        UUID id;
        try {
            id = UUID.fromString(args[1]);
        } catch (IllegalArgumentException invalid) {
            return unavailable();
        }
        return controls.teleportTargets(id, visit, summon).thenCompose(players -> {
            if (!controls.canOpen("teleport") || players.size() != 1) return unavailable();
            var target = players.getFirst();
            if (!target.id().equals(id)) return unavailable();
            boolean to = target.visit() && controls.available("tpa");
            boolean here = target.summon() && controls.available("tpahere");
            String suffix = " " + id + " " + args[2];
            if (args[0].equals("player") && (to || here)) {
                var page = new DialogPage(target.name(), 1, ROOT + " " + args[2]).playerTitle(id);
                TravelDialogs.requestButtons(page, to ? ROOT + " visit" + suffix : null, here ? ROOT + " summon" + suffix : null);
                return controls.show(page.json());
            }
            boolean summonRequest = args[0].equals("summon");
            boolean visitRequest = args[0].equals("visit") || args[0].equals("confirm");
            if (!(summonRequest && here || visitRequest && to)) return unavailable();
            if (args[0].equals("visit") && controls.enabled("tpconfirm")) {
                return controls.show(TravelDialogs.confirmVisit(id, target.name(), ROOT + " player" + suffix, ROOT + " confirm" + suffix));
            }
            controls.teleportRequest(id, summonRequest);
            return CompletableFuture.completedFuture(null);
        });
    }

    private CompletionStage<Void> list(String number, boolean visit, boolean summon) {
        return controls.teleportTargets(null, visit, summon).thenCompose(players -> {
            if (!controls.canOpen("teleport")) return unavailable();
            var picker = new PlayerPicker("teleport", title, SettingsDialogs.ROOT, "Choose which way to teleport.",
                    "Nobody is available for a teleport request right now.");
            return controls.show(picker.page(players.stream().map(t -> new PlayerPicker.Entry(t.id(), t.name())), number));
        });
    }

    private CompletionStage<Void> unavailable() {
        return controls.show(new DialogPage(title, 1, controls.canOpen("teleport") ? ROOT : SettingsDialogs.ROOT)
                .line("That teleport request is no longer available.").json());
    }
}

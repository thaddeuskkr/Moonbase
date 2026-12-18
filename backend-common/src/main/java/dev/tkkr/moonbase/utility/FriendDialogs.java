package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.Friendship.ListKind;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static dev.tkkr.moonbase.utility.DialogIcon.head;
import static dev.tkkr.moonbase.utility.DialogIcon.item;
import static dev.tkkr.moonbase.utility.DialogPage.UI;

/** No acceptance or removal is inferred from an old list or a name lookup. */
record FriendDialogs(UUID actor, SocialRepository repository, SettingsPanel.Controls controls, DialogSettings menu) {
    private static final String ROOT = UI + "friends";
    private static final String LIST = ROOT + " list ";

    static String view(UUID other) {
        return LIST + "view " + other;
    }

    // Terminal actions report their outcome through the normal chat and request handlers.
    static boolean finishes(List<String> args) {
        return args.size() == 5 && args.get(0).equals("ui") && args.get(1).equals("friends")
                && args.get(2).equals("list") && switch (args.get(3)) {
                    case "send", "mail", "tpa", "confirm-visit", "tpahere" -> true;
                    default -> false;
                };
    }

    CompletionStage<Void> open(String[] args, String input) {
        if (args.length > 0 && args[0].equals("request")) return request(args);
        return repository.preferences(actor).thenCompose(prefs -> {
            if (args.length == 0) return list(ListKind.FRIENDS, prefs, "1", null);
            var kind = switch (args[0]) {
                case "list" -> ListKind.FRIENDS;
                case "received" -> ListKind.RECEIVED;
                case "sent" -> ListKind.SENT;
                case "previous" -> ListKind.PREVIOUS;
                default -> null;
            };
            if (kind == null) return unavailable();
            if (args.length <= 2) return list(kind, prefs, args.length == 2 ? args[1] : "1", null);
            if (args.length != 3 && !(args.length == 4 && kind == ListKind.FRIENDS && args[1].equals("invite"))) return unavailable();
            UUID other;
            try {
                other = UUID.fromString(args[2]);
            } catch (IllegalArgumentException invalid) {
                return unavailable();
            }
            if (!other.toString().equals(args[2]) || !kind.contains(prefs, other) || !controls.available("friends")) {
                return unavailable();
            }
            if (kind == ListKind.FRIENDS) return friend(other, args, input);
            if (args[1].equals("view")) {
                return repository.playerNames(Set.of(other)).thenCompose(names -> {
                    String back = ROOT + " " + args[0];
                    var page = new DialogPage(names.getOrDefault(other, other.toString()), 1, back).playerTitle(other);
                    String prefix = ROOT + " " + args[0] + " ";
                    switch (kind) {
                        case RECEIVED -> page.line("Accept this friend request?")
                                .action(item("emerald"), "Accept Request", "Add each other as friends.", prefix + "accept " + other)
                                .action(item("barrier"), "Decline Request", "Dismiss this friend request.", prefix + "decline " + other);
                        case SENT -> page.line("Waiting for a response.").action(item("barrier"), "Cancel Request", "Withdraw your friend request.", prefix + "cancel " + other);
                        case PREVIOUS -> {
                            if (controls.requestTargetName(other) != null) page.action(item("feather"), "Send Friend Request", "Ask this player to be your friend.", prefix + "send " + other);
                            else page.line("A friend request is unavailable right now.");
                            page.action("Forget Contact", "Remove this old contact.", prefix + "forget " + other);
                        }
                    }
                    return controls.show(page.json());
                });
            }
            return switch (args[0] + " " + args[1]) {
                case "received accept" -> change(other, Friendship.ACCEPT);
                case "received decline" -> change(other, Friendship.DECLINE);
                case "sent cancel" -> change(other, Friendship.CANCEL);
                case "previous send" -> controls.requestTargetName(other) != null ? change(other, Friendship.REQUEST) : unavailable();
                case "previous forget" -> change(other, Friendship.FORGET);
                default -> unavailable();
            };
        });
    }

    private CompletionStage<Void> request(String[] args) {
        if (args.length < 2 || !DialogActions.pageNumber(args[1])) return unavailable();
        String friendsPage = args[1];
        if (args.length > 3) {
            UUID other = PlayerPicker.selection(args);
            if (other == null || controls.requestTargetName(other) == null) return unavailable();
            return change(other, Friendship.REQUEST, friendsPage);
        }
        String number = args.length == 3 ? args[2] : "1";
        if (!DialogActions.pageNumber(number)) return unavailable();
        return repository.friendRequestTargets(actor, controls.onlinePlayers()).thenCompose(ids -> {
            if (!controls.available("friends")) {
                return controls.show(new DialogPage(menu.title(), 1, SettingsDialogs.ROOT)
                        .line("You do not have permission to use this section.").json());
            }
            var picker = new PlayerPicker("friends request " + friendsPage, "Send Friend Request", LIST + friendsPage,
                    "Send a friend request to this player.", "Nobody is available for a friend request right now.");
            return controls.show(picker.page(controls, ids, number));
        });
    }

    private boolean section(String key) {
        return menu.label(key) != null && controls.canOpen(key);
    }

    private boolean allowed(String action) {
        return switch (action) {
            case "write", "mail" -> section("chat") && controls.available("mail");
            case "compose", "send" -> section("chat") && controls.available("message") && controls.available("msg");
            case "ask", "tpa", "confirm-visit" -> section("teleport") && controls.available("tpa");
            case "auto-on", "auto-off" -> section("teleport") && controls.available("tpauto");
            case "tpahere" -> section("teleport") && controls.available("tpahere");
            case "invite" -> section("groups") && controls.available("group");
            case "stats" -> section("stats") && controls.available("profile");
            default -> false;
        };
    }

    private CompletionStage<Void> friend(UUID other, String[] args, String input) {
        String action = args[1];
        if (action.equals("remove")) return change(other, Friendship.REMOVE);
        boolean removing = action.equals("confirm-remove");
        if (action.equals("view") || removing) {
            return repository.playerNames(Set.of(other)).thenCompose(names -> {
                String name = controls.onlineName(other);
                String display = name == null ? names.getOrDefault(other, other.toString()) : name;
                if (removing) {
                    return controls.show(new DialogPage("Remove " + display + "?", 1, view(other)).playerTitle(other)
                            .line("Removing this friend ends the friendship and clears auto-accept between you.")
                            .action(item("barrier"), "Remove Friend", "Remove each other from your friends lists.", LIST + "remove " + other).json());
                }
                var page = new DialogPage(display, 1, ROOT).playerTitle(other);
                if (name == null) {
                    page.line("Offline");
                    if (allowed("write")) page.action(item("paper"), "Send Mail…", "Write a message they can read later.", LIST + "write " + other);
                    if (allowed("stats")) page.action(item("writable_book"), "View Stats", "See this friend’s player stats.", LIST + "stats " + other);
                } else {
                    page.line("Online");
                    if (allowed("compose")) page.action(item("feather"), "Send Message…", "Write a private message.", LIST + "compose " + other);
                    TravelDialogs.requestButtons(page,
                            allowed("tpa") ? LIST + (controls.enabled("tpconfirm") ? "ask " : "tpa ") + other : null,
                            allowed("tpahere") ? LIST + "tpahere " + other : null);
                    if (allowed("invite")) page.action(item("name_tag"), "Invite to Group…", "Choose a group to invite them to.", LIST + "invite " + other);
                    if (allowed("stats")) page.action(item("writable_book"), "View Stats", "See this friend’s player stats.", LIST + "stats " + other);
                }
                if (allowed("auto-on")) {
                    boolean enabled = controls.trusted().contains(other);
                    page.toggle(item("ender_eye"), "Auto-Accept Teleport Requests", enabled ? "ON" : "OFF",
                            controls.enabled("tpauto") ? "Global auto-accept already covers allowed requests."
                                    : "Let this friend teleport to you. You stay where you are.",
                            LIST + (enabled ? "auto-off " : "auto-on ") + other);
                }
                page.action(item("barrier"), "Remove Friend…", "Review before ending this friendship.", LIST + "confirm-remove " + other);
                if (name == null && controls.available("seen")) {
                    return controls.lastSeen(other).thenCompose(seen -> controls.show(page.line(seen).json()));
                }
                return controls.show(page.json());
            });
        }
        if (!allowed(action)) return unavailable();
        if (action.equals("auto-on") || action.equals("auto-off")) {
            boolean enable = action.equals("auto-on");
            return relationships().trust(other, enable).thenCompose(error -> error == null
                    ? friend(other, new String[]{"list", "view", other.toString()}, null) : home(error));
        }
        if (action.equals("stats")) return controls.profile("", other);
        String name = controls.onlineName(other);
        if (action.equals("write") || action.equals("mail")) {
            if (name != null) return home("Your friend is online. Open their profile to send a message.");
            return repository.playerNames(Set.of(other)).thenCompose(names -> {
                String display = names.getOrDefault(other, other.toString());
                if (action.equals("write")) {
                    return controls.show(new DialogPage("Mail to " + display, 1, view(other)).playerTitle(other)
                            .text("message", "Message", 256).action(item("paper"), "Send Mail", "Leave this message in their inbox.", LIST + "mail " + other + " $(message)").json());
                }
                if (input == null || !allowed("mail") || controls.onlineName(other) != null) return unavailable();
                return controls.mail(new MailCommands.Recipient(other, display), input);
            });
        }
        if (name == null) return unavailable();
        // The player may have enabled confirmation since opening this page.
        String next = action.equals("tpa") && controls.enabled("tpconfirm") ? "ask" : action;
        return switch (next) {
            case "compose" -> controls.show(new DialogPage("Message " + name, 1, view(other)).playerTitle(other)
                    .text("message", "Private Message", 256).action("Send", "Send this private message now.", LIST + "send " + other + " $(message)").json());
            case "send" -> input == null ? unavailable() : controls.message(other, input);
            case "ask" -> controls.show(TravelDialogs.confirmVisit(other, name, view(other), LIST + "confirm-visit " + other));
            case "tpa", "confirm-visit", "tpahere" -> {
                controls.teleportRequest(other, action.equals("tpahere"));
                yield CompletableFuture.completedFuture(null);
            }
            case "invite" -> new GroupDialogs(actor, repository, controls, menu.label("groups"))
                    .inviteFriend(other, LIST + "invite " + other, args.length == 4 ? args[3] : null);
            default -> unavailable();
        };
    }

    private CompletionStage<Void> change(UUID other, Friendship action) {
        return change(other, action, "1");
    }

    private CompletionStage<Void> change(UUID other, Friendship action, String number) {
        return relationships().change(other, action).thenCompose(message ->
                repository.preferences(actor).thenCompose(prefs -> list(ListKind.FRIENDS, prefs, number, message)));
    }

    private FriendActions relationships() {
        return new FriendActions(actor, repository, controls);
    }

    private CompletionStage<Void> unavailable() {
        return home("That option is no longer available.");
    }

    private CompletionStage<Void> home(String message) {
        return repository.preferences(actor).thenCompose(prefs -> list(ListKind.FRIENDS, prefs, "1", message));
    }

    private CompletionStage<Void> list(ListKind kind, Map<String, Boolean> prefs, String number, String message) {
        if (!DialogActions.pageNumber(number)) return unavailable();
        var ids = kind.players(prefs);
        return repository.playerNames(ids).thenCompose(names -> {
            String key = switch (kind) {
                case FRIENDS -> "list";
                case SENT -> "sent";
                case RECEIVED -> "received";
                case PREVIOUS -> "previous";
            };
            var page = new DialogPage(switch (kind) {
                case FRIENDS -> menu.label("friends");
                case RECEIVED -> "Friend Requests";
                case SENT -> "Sent Requests";
                case PREVIOUS -> "Previous Contacts";
            }, 1, kind == ListKind.FRIENDS ? SettingsDialogs.ROOT : ROOT);
            if (message != null) page.line(message);
            var online = new java.util.HashSet<UUID>();
            if (kind == ListKind.FRIENDS) {
                ids.stream().filter(id -> controls.onlineName(id) != null).forEach(online::add);
                page.line(online.size() + " online  ·  " + ids.size() + " / " + RequestAudience.MAX_FRIENDS + " friends");
            } else if (kind == ListKind.PREVIOUS) {
                page.line("These contacts were on your old list. Send a request to become friends.");
            } else if (ids.isEmpty()) page.line("No pending requests.");
            var sorted = ids.stream().sorted(Comparator.comparing((UUID id) -> !online.contains(id))
                    .thenComparing(id -> names.getOrDefault(id, id.toString()), String.CASE_INSENSITIVE_ORDER)).toList();
            var slice = ChatPage.of(sorted, number);
            for (UUID id : slice.entries()) {
                String name = names.getOrDefault(id, id.toString());
                String route = ROOT + " " + key + " view " + id;
                if (kind == ListKind.FRIENDS) page.toggle(head(id), name, online.contains(id) ? "Online" : "Offline",
                        online.contains(id) ? "See ways to contact this friend." : "See when this friend was last online.", route);
                else page.action(head(id), name, switch (kind) {
                    case RECEIVED -> "Accept or decline this friend request.";
                    case SENT -> "Review or cancel your request.";
                    default -> "Review this previous contact.";
                }, route);
            }
            SettingsDialogs.navigate(page, "friends " + key, slice);
            if (kind == ListKind.FRIENDS) {
                page.action(item("feather"), "Send Friend Request…", "Choose an online player to send a friend request.", ROOT + " request " + slice.number())
                        .action(item("paper"), "Friend Requests (" + ListKind.RECEIVED.count(prefs) + ")", "Review incoming friend requests.", ROOT + " received")
                        .action(item("writable_book"), "Sent Requests (" + ListKind.SENT.count(prefs) + ")", "Check or cancel outgoing requests.", ROOT + " sent");
                if (ListKind.PREVIOUS.count(prefs) > 0) page.action(item("book"), "Previous Contacts", "Find players from your old friends list.", ROOT + " previous");
                page.action(item("clock_00"), "Refresh", "Update who’s online.", LIST + slice.number());
            }
            return controls.show(page.json());
        });
    }
}

package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupChange;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupInvitation;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.GroupNames;
import dev.tkkr.moonbase.core.service.GroupPrivacy;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;

import static dev.tkkr.moonbase.utility.DialogIcon.head;
import static dev.tkkr.moonbase.utility.DialogIcon.item;
import static dev.tkkr.moonbase.utility.DialogPage.UI;

/** A page never implicitly switches the active group. Every group-specific route carries its UUID. */
public final class GroupDialogs {
    public interface Actions {
        Instant now();
        int inviteMinutes();
        boolean reserved(String normalizedName);
        GroupVoice voice();
        Dashboard.Output output();
        void created(Group group);
        void privacyChanged(GroupChange change);
        void joined(Group group);
        void invited(Group group, UUID target);
        CompletionStage<Void> select(Group group);
        void changed(Group group, GroupAction action, UUID target, String value, GroupChange result);
    }

    private static final String ROOT = UI + "groups";
    private final UUID actor;
    private final SocialRepository repository;
    private final SettingsPanel.Controls controls;
    private final Actions actions;
    private final String title;

    GroupDialogs(UUID actor, SocialRepository repository, SettingsPanel.Controls controls, String title) {
        this.actor = actor;
        this.repository = repository;
        this.controls = controls;
        this.actions = controls.groups();
        this.title = title;
    }

    static boolean finishes(List<String> args) {
        return args.size() == 4 && args.get(0).equals("ui") && args.get(1).equals("groups") && args.get(3).equals("voice");
    }

    CompletionStage<Void> open(String[] args, String password) {
        // GroupVoice owns the membership read so a subsequent leave cancels even a slow join.
        if (args.length == 2 && args[1].equals("voice")) {
            UUID id;
            try {
                id = UUID.fromString(args[0]);
            } catch (IllegalArgumentException invalid) {
                return unavailable();
            }
            if (!id.toString().equals(args[0]) || password != null) return unavailable();
            actions.voice().join(actor, id, controls, actions.output());
            return CompletableFuture.completedFuture(null);
        }
        return repository.memberships(actor).thenCompose(all -> {
            if (!controls.available("group")) return unavailable();
            if (args.length == 0) {
                var page = new DialogPage(title, 2, SettingsDialogs.ROOT);
                if (all.isEmpty()) page.line("Join a group or create your own.");
                if (all.size() < GroupAction.MAX_MEMBERSHIPS
                        && all.stream().filter(m -> m.role() == GroupRole.OWNER).count() < GroupAction.MAX_OWNED) {
                    page.action(item("writable_book"), "Create Group…", "Name a group and choose who can join.", ROOT + " create");
                }
                page.action(item("paper"), "Invitations", "Review your group invitations.", ROOT + " invitations")
                        .action(item("spyglass"), "Browse Groups", "Find listed groups to join.", ROOT + " browse")
                        .action(item("trial_key"), "Join with Password…", "Enter a group name and password.", ROOT + " protected");
                all.stream().filter(m -> !m.inactive()).findFirst().ifPresent(m -> voiceButton(page, m.group()));
                all.stream().sorted(Comparator.comparing(m -> m.group().normalizedName())).forEach(m ->
                        page.action(item("name_tag"), (m.inactive() ? "" : "★ ") + m.group().name(), "Open group details and options.", route(m.group())));
                return show(page);
            }
            return switch (args[0]) {
                case "create" -> create(args, password);
                case "protected" -> joinProtected(args, password);
                case "invitations", "browse" -> discover(args, all, password);
                default -> all.stream().filter(m -> m.group().id().toString().equals(args[0])).findFirst()
                        .map(m -> manage(m, args, password)).orElseGet(this::unavailable);
            };
        }).exceptionallyCompose(error -> failure(error, this::problem));
    }

    static CompletionStage<Void> failure(Throwable error, java.util.function.Function<String, CompletionStage<Void>> respond) {
        while (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        if (!(error instanceof GroupException failure)) return CompletableFuture.failedFuture(error);
        return respond.apply(switch (failure.failure()) {
            case INVALID_PASSWORD, NOT_FOUND, INVITE_REQUIRED -> "Check the group name and password.";
            case PASSWORD_RATE_LIMITED -> "Too many attempts. Wait a minute before trying again.";
            case NAME_TAKEN -> "That group name is already taken.";
            case INVITES_DISABLED -> "That player is not accepting invitations.";
            case BANNED -> "That player is banned from this group.";
            case ALREADY_MEMBER -> "That player is already a member.";
            case INVALID_TARGET -> "That player is no longer available for this action.";
            case INVITE_MISSING_OR_EXPIRED -> "That invitation is no longer available.";
            case MEMBER_LIMIT, OWNER_LIMIT -> "The group membership or ownership limit has been reached.";
            default -> "That action is no longer available. Check your membership and role.";
        });
    }

    CompletionStage<Void> inviteFriend(UUID other, String route, String selection) {
        String back = FriendDialogs.view(other);
        return repository.memberships(actor).thenCombine(repository.memberships(other), (mine, theirs) ->
                mine.stream().map(GroupMembership::group)
                        .filter(group -> theirs.stream().noneMatch(m -> m.group().id().equals(group.id())))
                        .sorted(Comparator.comparing(Group::normalizedName)).toList()
        ).thenCompose(groups -> {
            String name = controls.onlineName(other);
            if (name == null || !controls.available("group") || !controls.available("friends")) {
                return show(new DialogPage("Invitation Unavailable", 1, back));
            }
            var page = new DialogPage("Invite " + name, 1, back).playerTitle(other);
            if (selection == null) {
                page.line(groups.isEmpty() ? "No groups available. Join or create a group this friend hasn’t joined."
                        : "Choose a group to send an invitation.");
                for (Group group : groups) page.action(item("name_tag"), group.name(), "Invite your friend to this group.", route + " " + group.id());
                return show(page);
            }
            Group selected = groups.stream().filter(group -> group.id().toString().equals(selection)).findFirst().orElse(null);
            if (selected == null) return show(page.line("That group is no longer available."));
            return repository.friends(actor, other).thenCompose(friends -> {
                if (!friends || controls.onlineName(other) == null || !controls.available("group") || !controls.available("friends")) {
                    return show(page.line("That invitation is no longer available."));
                }
                return invite(selected, other)
                        .thenCompose(v -> show(page.line("Invitation sent to " + name + " for " + selected.name() + ".")))
                        .exceptionallyCompose(error -> failure(error, message -> show(page.line(message))));
            });
        });
    }

    CompletionStage<Void> invite(Group group, UUID target) {
        Instant now = actions.now();
        return repository.invite(group.id(), actor, target, now.plus(actions.inviteMinutes(), ChronoUnit.MINUTES), now)
                .thenRun(() -> actions.invited(group, target));
    }

    private CompletionStage<Void> invitePlayer(GroupMembership member, String[] args) {
        Group group = member.group();
        if (!controls.canOpen("groups") || !controls.available("group")) return unavailable();
        if (args.length > 3) {
            UUID target = PlayerPicker.selection(args);
            String name = target == null ? null : controls.requestTargetName(target);
            if (name == null) return unavailable();
            return invite(group, target).thenCompose(v -> overview(member, "Invitation sent to " + name + "."));
        }
        String number = args.length == 3 ? args[2] : "1";
        if (!DialogActions.pageNumber(number)) return unavailable();
        return repository.groupInviteTargets(group.id(), actor, controls.onlinePlayers(), actions.now()).thenCompose(ids -> {
            if (!controls.canOpen("groups") || !controls.available("group")) return unavailable();
            var picker = new PlayerPicker("groups " + group.id() + " invite", "Invite to " + group.name(), route(group),
                    "Send an invitation to " + group.name() + ".", "Nobody is available to invite to this group right now.");
            return controls.show(picker.page(controls, ids, number));
        });
    }

    private CompletionStage<Void> joinProtected(String[] args, String password) {
        if (args.length == 1) {
            return show(new DialogPage("Join with Password", 1, ROOT).text("Group Name", 32).password()
                    .action("Join Group", "Join using the details above.", ROOT + " protected $(name) $(password)"));
        }
        if (args.length != 2 || password == null || !args[1].matches("[a-zA-Z0-9_-]{1,32}")) return unavailable();
        return repository.joinGroup(actor, args[1], password, false, actions.now()).thenCompose(this::joined);
    }

    private CompletionStage<Void> joined(Group group) {
        actions.joined(group);
        return detail(group.id(), "Joined " + group.name() + ".");
    }

    private CompletionStage<Void> create(String[] args, String password) {
        if (args.length == 1) {
            return show(new DialogPage("Create Group", 1, ROOT)
                    .line("Use 1–32 letters, numbers, underscores or hyphens.")
                    .text("Group Name", 32)
                    .choice("access", "Access", "invite-only", "invite-only", "Invite Only", "public", "Public",
                            "password", "Password")
                    .action(item("writable_book"), "Create Group", "Create a group with this access setting.", ROOT + " create $(access) $(name)"));
        }
        if (args.length != 3 || !validName(args[2])) return problem("Choose a valid name that isn't a chat channel.");
        if (args[1].equals("password") && password == null) {
            return show(new DialogPage("Create " + args[2], 1, ROOT + " create")
                    .line("This group will be hidden. You can list it later under Access & password.").password()
                    .action(item("writable_book"), "Create Group", "Create a hidden group with this password.", ROOT + " create password " + args[2] + " $(password)"));
        }
        var visibility = switch (args[1]) {
            case "public" -> GroupVisibility.PUBLIC;
            case "invite-only" -> GroupVisibility.INVITE_ONLY;
            case "password" -> GroupVisibility.PRIVATE;
            default -> null;
        };
        if (visibility == null || visibility.requiresPassword() != (password != null)) return unavailable();
        return repository.createGroup(actor, args[2], visibility, password).thenCompose(group -> {
            actions.created(group);
            return detail(group.id(), "Group created.");
        });
    }

    private boolean validName(String name) {
        return name.matches("[a-zA-Z0-9_-]{1,32}") && !actions.reserved(GroupNames.normalize(name));
    }

    private CompletionStage<Void> discover(String[] args, List<GroupMembership> all, String password) {
        boolean invites = args[0].equals("invitations");
        CompletionStage<List<Group>> groups = invites
                ? repository.invitations(actor, actions.now()).thenApply(list -> list.stream().map(GroupInvitation::group).toList())
                : repository.listGroups(false).thenApply(list -> list.stream().filter(g -> g.visibility().listed())
                        .filter(g -> all.stream().noneMatch(m -> m.group().id().equals(g.id()))).toList());
        return groups.thenCompose(entries -> {
            if (!controls.available("group")) return unavailable();
            String back = ROOT + " " + args[0];
            if (args.length <= 2) {
                var page = new DialogPage(invites ? "Invitations" : "Browse Groups", 1, ROOT);
                if (entries.isEmpty()) page.line(invites ? "No pending invitations." : "No listed groups to join.");
                var slice = ChatPage.of(entries, args.length == 2 ? args[1] : "1");
                for (var group : slice.entries()) {
                    String suffix = !invites && group.passwordProtected() ? " · Password" : "";
                    page.action(item("name_tag"), group.name() + suffix, invites ? "Review this invitation." : "See how to join this group.", back + " view " + group.id());
                }
                SettingsDialogs.navigate(page, "groups " + args[0], slice);
                return show(page);
            }
            if (args.length != 3) return unavailable();
            Group group = entries.stream().filter(g -> g.id().toString().equals(args[2])).findFirst().orElse(null);
            if (group == null) return unavailable();
            if (args[1].equals("view")) {
                var page = new DialogPage(group.name(), 1, back);
                String route = back + " join " + group.id();
                if (!invites && group.passwordProtected()) {
                    page.password();
                    route += " $(password)";
                }
                page.action(invites ? "Accept Invitation" : "Join Group", "Become a member of this group.", route);
                if (invites) page.action("Decline Invitation", "Dismiss this group invitation.", back + " decline " + group.id());
                return show(page);
            }
            if (invites && args[1].equals("decline")) {
                return repository.declineInvite(actor, group.name(), actions.now()).thenCompose(v -> open(new String[]{"invitations"}, null));
            }
            if (!args[1].equals("join") || (!invites && group.passwordProtected() && password == null)) return unavailable();
            return (invites ? repository.acceptInvite(actor, group.name(), actions.now())
                    : repository.joinGroup(actor, group.name(), password, false, actions.now())).thenCompose(this::joined);
        });
    }

    private static String route(Group group) {
        return ROOT + " " + group.id();
    }

    private CompletionStage<Void> detail(UUID group, String notice) {
        return repository.memberships(actor).thenCompose(all -> all.stream().filter(m -> m.group().id().equals(group))
                .findFirst().map(m -> overview(m, notice)).orElseGet(this::unavailable));
    }

    private void voiceButton(DialogPage page, Group group) {
        if (actions.voice().available()) {
            String warning = controls.enabled("vanish") ? " Group members can hear you while vanished." : "";
            page.action(item("goat_horn"), "Join Group Voice", "Join voice for " + group.name()
                    + ". This replaces your current Plasmo voice group." + warning, route(group) + " voice");
        }
    }

    private CompletionStage<Void> overview(GroupMembership member, String notice) {
        Group group = member.group();
        String root = route(group);
        var page = new DialogPage(group.name(), 2, ROOT)
                .line(role(member.role()) + "  ·  " + group.visibility().description() + (member.inactive() ? "" : "  ·  Selected"));
        if (notice != null) page.line(notice);
        page.action(item("totem_of_undying"), "Members", "See who belongs to this group.", root + " members")
                .action(item("feather"), "Invite Player…", "Choose an online player to invite to this group.", root + " invite");
        voiceButton(page, group);
        if (member.inactive()) page.action(item("emerald"), "Select Group", "Make this your active group.", root + " select");
        if (GroupAction.REVOKE.permitted(member.role())) page.action(item("paper"), "Pending Invites", "Review or revoke invitations.", root + " pending");
        if (member.role() == GroupRole.OWNER) {
            page.action(item("trial_key"), "Access & Password", "Choose how players can join.", root + " access")
                    .action(item("barrier"), "Banned Players", "Review or lift group bans.", root + " bans")
                    .action(item("name_tag"), "Rename…", "Pick a new group name.", root + " rename")
                    .action(item("tnt_minecart"), "Disband…", "Review before deleting the group.", root + " disband");
        } else page.action(item("iron_door"), "Leave Group…", "Review before leaving this group.", root + " leave");
        return show(page);
    }

    private CompletionStage<Void> access(Group group, String[] args, String password) {
        String root = route(group) + " access";
        if (args.length == 2) {
            var page = new DialogPage("Access · " + group.name(), 1, route(group))
                    .line("Current access · " + group.visibility().description())
                    .action(item("trial_key"), group.passwordProtected() ? "Change Password…" : "Set Password…", "Choose a new group password.", root + " password");
            if (group.passwordProtected()) {
                boolean listed = group.visibility().listed();
                page.toggle(item("spyglass"), "Listed in Browse Groups", listed ? "ON" : "OFF", "Show this group in public searches.", root + " listing " + (listed ? "off" : "on"));
            }
            if (group.visibility() != GroupVisibility.INVITE_ONLY) page.action(item("paper"), "Make Invite Only…", "Require an invitation to join.", root + " invite-only");
            if (group.visibility() != GroupVisibility.PUBLIC) page.action(item("oak_door"), "Make Public…", "Let anyone join without a password.", root + " public");
            return show(page);
        }
        GroupPrivacy change;
        if (args[2].equals("password") && args.length == 3) {
            if (password == null) {
                return show(new DialogPage("Password · " + group.name(), 1, root)
                        .line(group.passwordProtected() ? "This replaces the old password." : "This will hide the group from Browse groups.")
                        .password().action(item("trial_key"), "Set Password", "Require this password to join by name.", root + " password $(password)"));
            }
            change = GroupPrivacy.parse(new String[]{"password", password});
        } else if (args[2].equals("listing") && args.length == 4 && group.passwordProtected()
                && Set.of("on", "off").contains(args[3])) {
            change = GroupPrivacy.parse(new String[]{"listing", args[3]});
        } else if (Set.of("public", "invite-only").contains(args[2])) {
            if (args.length == 3) {
                var page = new DialogPage("Make " + group.name() + " " + args[2] + "?", 1, root)
                        .line(args[2].equals("public") ? "Anyone can find and join this group." : "New members will need an invitation.");
                if (group.passwordProtected()) page.line("This removes the current password.");
                return show(page.action("Confirm Access Change", "Apply the new joining rules.", root + " " + args[2] + " confirm"));
            }
            if (args.length != 4 || !args[3].equals("confirm")) return unavailable();
            change = GroupPrivacy.parse(new String[]{"privacy", args[2]});
        } else return unavailable();
        if (!controls.available("group")) return unavailable();
        return repository.changePrivacy(actor, group.id(), change).thenCompose(result -> {
            actions.privacyChanged(result);
            if (args[2].equals("listing")) return access(result.group(), new String[]{args[0], "access"}, null);
            return detail(group.id(), args[2].equals("password") ? "Password updated." : "Access updated.");
        });
    }

    private CompletionStage<Void> manage(GroupMembership member, String[] args, String password) {
        if (args.length == 1) return overview(member, null);
        Group group = member.group();
        String root = route(group);
        boolean owner = member.role() == GroupRole.OWNER;
        switch (args[1]) {
            case "access" -> {
                return owner ? access(group, args, password) : unavailable();
            }
            case "select" -> {
                return actions.select(group).thenCompose(v -> detail(group.id(), "Group selected."));
            }
            case "invite" -> {
                return invitePlayer(member, args);
            }
            case "rename" -> {
                if (!owner) return unavailable();
                if (args.length == 2) return show(new DialogPage("Rename " + group.name(), 1, root)
                        .text("New Group Name", 32).action(item("name_tag"), "Rename", "Save the new group name.", root + " rename $(name)"));
                if (args.length != 3 || !validName(args[2])) return problem("Choose a valid name that isn't a chat channel.");
                return apply(group, GroupAction.RENAME, actor, args[2]);
            }
            case "leave", "disband" -> {
                boolean disband = args[1].equals("disband");
                if (owner != disband) return unavailable();
                if (args.length == 2) {
                    String label = disband ? "Disband" : "Leave";
                    return show(new DialogPage(label + " " + group.name() + "?", 1, root)
                            .line(disband ? "This removes everyone and deletes the group permanently." : "You will lose access to this group.")
                            .action(label + " Group", disband ? "Delete this group for everyone." : "End your membership.",
                                    root + " " + args[1] + " " + group.name()));
                }
                if (args.length != 3 || !args[2].equals(group.name())) return unavailable();
                return apply(group, disband ? GroupAction.DISBAND : GroupAction.LEAVE, actor, group.name());
            }
            case "members" -> {
                return repository.groupRoles(group.id()).thenCompose(roles -> roster(member, args, roles, roles.keySet()));
            }
            case "pending", "bans" -> {
                boolean bans = args[1].equals("bans");
                if (!(bans ? GroupAction.UNBAN : GroupAction.REVOKE).permitted(member.role())) return unavailable();
                return (bans ? repository.bannedPlayers(group.id()) : repository.groupInvitees(group.id(), actions.now()))
                        .thenCompose(ids -> roster(member, args, Map.of(), ids));
            }
            default -> { return unavailable(); }
        }
    }

    private CompletionStage<Void> roster(GroupMembership member, String[] args, Map<UUID, GroupRole> roles, Set<UUID> ids) {
        Group group = member.group();
        String root = route(group);
        String list = root + " " + args[1];
        boolean members = args[1].equals("members");
        if (members && roles.get(actor) != member.role()) return unavailable();
        if (args.length <= 3) {
            var page = new DialogPage(group.name() + " · " + switch (args[1]) {
                case "members" -> "Members";
                case "pending" -> "Pending Invites";
                default -> "Banned Players";
            }, 1, root);
            if (ids.isEmpty()) page.line("No players to show.");
            return repository.playerNames(ids).thenCompose(names -> {
                var ordered = ids.stream().sorted(Comparator.comparingInt((UUID id) -> members ? roles.get(id).ordinal() : 0)
                        .thenComparing(id -> names.getOrDefault(id, id.toString()), String.CASE_INSENSITIVE_ORDER)).toList();
                var slice = ChatPage.of(ordered, args.length == 3 ? args[2] : "1");
                for (UUID id : slice.entries()) {
                    String name = names.getOrDefault(id, id.toString());
                    page.action(head(id), members ? name + " · " + role(roles.get(id)) : name,
                            members ? "View this member’s role and options." : args[1].equals("pending")
                                    ? "Review this invitation." : "Review this group ban.", list + " view " + id);
                }
                SettingsDialogs.navigate(page, "groups " + group.id() + " " + args[1], slice);
                return show(page);
            });
        }
        UUID target = ids.stream().filter(id -> id.toString().equals(args[3])).findFirst().orElse(null);
        if (target == null) return unavailable();
        return repository.playerNames(Set.of(target)).thenCompose(names -> {
            String name = names.getOrDefault(target, target.toString());
            var choices = switch (args[1]) {
                case "bans" -> List.of(GroupAction.UNBAN);
                case "pending" -> List.of(GroupAction.REVOKE);
                default -> List.of(GroupAction.KICK, GroupAction.BAN, GroupAction.PROMOTE, GroupAction.DEMOTE, GroupAction.TRANSFER);
            };
            var allowed = choices.stream().filter(a -> a.permitted(member.role()) && (!members ||
                    !target.equals(actor) && a.eligible(member.role(), roles.get(target)))).toList();
            if (args[2].equals("view") && args.length == 4) {
                var page = new DialogPage(name, 1, list).playerTitle(target).line(group.name() + (members ? " · " + role(roles.get(target)) : ""));
                for (GroupAction action : allowed) page.action(label(action) + "…", hint(action), list + " " + action + " " + target);
                return show(page);
            }
            GroupAction action = allowed.stream().filter(a -> a.name().equals(args[2])).findFirst().orElse(null);
            if (action == null) return unavailable();
            if (args.length == 4) {
                var page = new DialogPage(label(action) + "?", 1, list + " view " + target)
                        .line(head(target), name + "  ·  " + group.name());
                if (action == GroupAction.TRANSFER) page.line("You will become a member and lose owner permissions.");
                if (action == GroupAction.BAN) page.line("This removes the player and blocks them from joining again.");
                return show(page.action(label(action), hint(action), list + " " + action + " " + target + " confirm"));
            }
            if (args.length != 5 || !args[4].equals("confirm")) return unavailable();
            return apply(group, action, target, name);
        });
    }

    private CompletionStage<Void> apply(Group group, GroupAction action, UUID target, String value) {
        if (!controls.available("group")) return unavailable();
        return repository.manage(actor, group.id(), action, target, value).thenCompose(result -> {
            actions.changed(group, action, target, value, result);
            if (action == GroupAction.LEAVE || action == GroupAction.DISBAND) return open(new String[0], null);
            return detail(group.id(), action == GroupAction.RENAME ? "Group renamed." : label(action) + " · " + value + " ✓");
        });
    }

    private static String role(GroupRole role) {
        return role.name().charAt(0) + role.name().substring(1).toLowerCase(Locale.ROOT);
    }

    private static String hint(GroupAction action) {
        return switch (action) {
            case KICK -> "Remove this player from the group.";
            case BAN -> "Remove this player and block rejoining.";
            case PROMOTE -> "Give this member manager permissions.";
            case DEMOTE -> "Remove this member’s manager permissions.";
            case TRANSFER -> "Make this player owner and step down.";
            case REVOKE -> "Cancel this player’s invitation.";
            case UNBAN -> "Allow this player to join again.";
            default -> throw new IllegalArgumentException("Not a roster action");
        };
    }

    private static String label(GroupAction action) {
        return switch (action) {
            case KICK -> "Remove Member";
            case BAN -> "Ban Player";
            case PROMOTE -> "Promote to Manager";
            case DEMOTE -> "Demote to Member";
            case TRANSFER -> "Transfer Ownership";
            case REVOKE -> "Revoke Invitation";
            case UNBAN -> "Unban Player";
            default -> throw new IllegalArgumentException("Not a roster action");
        };
    }

    private CompletionStage<Void> unavailable() {
        return problem("This option is no longer available.");
    }

    private CompletionStage<Void> problem(String message) {
        return show(new DialogPage(title, 1, ROOT).line(message).action(item("name_tag"), "View Groups", "Return to your groups.", ROOT));
    }

    private CompletionStage<Void> show(DialogPage page) {
        if (!controls.available("group")) return controls.show(new DialogPage(title, 1, SettingsDialogs.ROOT)
                .line("Groups are unavailable.").json());
        return controls.show(page.json());
    }
}

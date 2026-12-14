package dev.tkkr.moonbase.utility;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * {@code /mail [read [page]] | send <player> <message> | clear [all|read|<number>]}, shared by Velocity and standalone
 * backends. Letters are numbered oldest first, so a number stays the same while new mail arrives.
 */
public final class MailCommands {
    /** Letters shown on each page of {@code /mail read}. */
    public static final int PAGE_SIZE = 8;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    private static final String USAGE = "<red>Usage: " + ClickArguments.suggest("/mail read ", "/mail [read [page]]")
            + ", " + ClickArguments.suggest("/mail send ", "/mail send <player> <message>") + ", or "
            + ClickArguments.suggest("/mail clear ", "/mail clear [all|read|number]") + "</red>";

    /** A player who has joined before and can receive mail. */
    public record Recipient(UUID id, String name) {
    }

    /** The player running a mail command, and what their platform provides. */
    public interface Sender {
        UUID id();

        String name();

        /** Sends a configurable {@code backend} response with the response prefix. */
        void send(String key, String fallback, Map<String, String> values);

        boolean allowed(String permission);

        /** Completes with the player who joined with {@code name}, or null when no such player has joined. */
        CompletionStage<Recipient> find(String name);

        /**
         * Completes with whether the sender may send {@code text} to {@code recipient}, checking the message, mutes,
         * ignores, and whether the recipient accepts private messages. Tells the sender why when it completes false.
         */
        CompletionStage<Boolean> authorize(Recipient recipient, String text);

        /** Tells {@code recipient} about the new letter when they are online. */
        void delivered(Recipient recipient);
    }

    private final MailStore store;
    private final Clock clock;
    private final Supplier<UtilitySettings.Mail> limits;
    private final Consumer<String> logger;
    /** When each player may send mail again, in epoch milliseconds. */
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    public MailCommands(MailStore store, Clock clock, Supplier<UtilitySettings.Mail> limits, Consumer<String> logger) {
        this.store = store;
        this.clock = clock;
        this.limits = limits;
        this.logger = logger;
    }

    public CompletionStage<Void> execute(Sender sender, String[] args) {
        String action = args.length == 0 ? "read" : args[0].toLowerCase(Locale.ROOT);
        CompletionStage<Void> result = switch (action) {
            case "read" -> args.length > 2 ? usage(sender) : read(sender, args.length == 2 ? args[1] : "1");
            case "send" -> args.length < 3 ? usage(sender)
                    : send(sender, args[1], String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
            case "clear" -> args.length > 2 ? usage(sender) : clear(sender, args.length == 2 ? args[1] : "all");
            default -> usage(sender);
        };
        return result.exceptionally(failure -> {
            Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                    ? failure.getCause() : failure;
            logger.accept("Could not complete a Moonbase mail command for " + sender.name() + ": " + cause);
            sender.send("mail-failed", "<red>Moonbase could not reach your mailbox. Please try again or contact an "
                    + "administrator.</red>", Map.of());
            return null;
        });
    }

    /** Tells a player who just joined how many unread letters they have, if any. */
    public CompletionStage<Void> joined(UUID player, Sender messages) {
        return store.unread(player, limits.get()).thenAccept(count -> {
            if (count > 0) {
                messages.send("mail-unread", "<yellow>You have <count> unread mail message(s). Use "
                        + ClickArguments.run("/mail read", "green") + " to read them.</yellow>",
                        Map.of("count", Integer.toString(count)));
            }
        }).exceptionally(failure -> {
            logger.accept("Could not check Moonbase mail for " + player + ": " + failure);
            return null;
        });
    }

    /** Forgets a player's send cooldown once it has ended, so the map does not grow with every sender. */
    public void prune() {
        long now = clock.millis();
        cooldowns.values().removeIf(until -> until <= now);
    }

    private CompletionStage<Void> read(Sender sender, String pageArgument) {
        int page = number(pageArgument);
        if (page < 1) {
            return usage(sender);
        }
        return store.mailbox(sender.id(), limits.get()).thenCompose(letters -> {
            if (letters.isEmpty()) {
                sender.send("mail-empty", "<gray>You have no mail.</gray>", Map.of());
                return done();
            }
            int pages = (letters.size() + PAGE_SIZE - 1) / PAGE_SIZE;
            if (page > pages) {
                sender.send("mail-page-missing", "<red>There is no page <page>. Your mail has <pages> page(s).</red>",
                        Map.of("page", Integer.toString(page), "pages", Integer.toString(pages)));
                return done();
            }
            long unread = letters.stream().filter(letter -> !letter.read()).count();
            sender.send("mail-header", "<gold>Mail</gold> <gray>· <unread> unread of <count> · page <page> of "
                            + "<pages></gray>", Map.of("unread", Long.toString(unread),
                    "count", Integer.toString(letters.size()), "page", Integer.toString(page),
                    "pages", Integer.toString(pages)));
            Instant now = clock.instant();
            List<UUID> opened = new ArrayList<>();
            for (int index = (page - 1) * PAGE_SIZE; index < Math.min(letters.size(), page * PAGE_SIZE); index++) {
                MailStore.Letter letter = letters.get(index);
                Map<String, String> values = Map.of("number", Integer.toString(index + 1),
                        "sender", letter.senderName(), "message", letter.text(), "date", DATE.format(letter.sent()),
                        "age", ActivityCommands.format(Math.max(0, Duration.between(letter.sent(), now).toMillis())));
                if (letter.read()) {
                    sender.send("mail-entry", "<gray><number>. <sender> · <age> ago:</gray> <message>", values);
                } else {
                    opened.add(letter.id());
                    sender.send("mail-entry-unread",
                            "<gray><number>.</gray> <yellow>New</yellow> <white><sender></white> <gray>· <age> ago:</gray> "
                                    + "<message>", values);
                }
            }
            if (page < pages) {
                sender.send("mail-next", "<gray>Use " + ClickArguments.run("<command>", "green")
                        + " for the next page.</gray>",
                        Map.of("command", "/mail read " + (page + 1)));
            } else {
                sender.send("mail-clear-hint", "<gray>Use "
                        + ClickArguments.suggest("/mail clear", "/mail clear", "green")
                        + " to delete all of your mail, "
                        + ClickArguments.suggest("/mail clear read", "/mail clear read", "green")
                        + " for the messages you have read, or "
                        + ClickArguments.suggest("/mail clear ", "/mail clear <number>", "green") + " for one.</gray>",
                        Map.of());
            }
            return opened.isEmpty() ? done() : store.markRead(sender.id(), opened);
        });
    }

    private CompletionStage<Void> send(Sender sender, String name, String text) {
        if (name.length() > 64) {
            sender.send("mail-unknown-player", "<red>No player named <player> has played here before.</red>",
                    Map.of("player", name.substring(0, 64)));
            return done();
        }
        Long until = cooldowns.get(sender.id());
        long remaining = until == null ? 0 : until - clock.millis();
        if (remaining > 0 && !sender.allowed("moonbase.bypass.mail_cooldown")) {
            sender.send("mail-cooldown", "<red>Wait <seconds> more second(s) before sending more mail.</red>",
                    Map.of("seconds", Long.toString((remaining + 999) / 1000)));
            return done();
        }
        return sender.find(name).thenCompose(recipient -> {
            if (recipient == null) {
                sender.send("mail-unknown-player", "<red>No player named <player> has played here before.</red>",
                        Map.of("player", name));
                return done();
            }
            if (recipient.id().equals(sender.id())) {
                sender.send("mail-self", "<red>You cannot send mail to yourself.</red>", Map.of());
                return done();
            }
            return sender.authorize(recipient, text).thenCompose(allowed -> {
                if (!allowed) {
                    return done();
                }
                UtilitySettings.Mail mail = limits.get();
                var letter = new MailStore.Letter(UUID.randomUUID(), recipient.id(), sender.id(), sender.name(),
                        clock.instant(), text, false);
                return store.send(letter, mail).thenAccept(delivery -> {
                    Map<String, String> values = Map.of("player", recipient.name(),
                            "limit", Integer.toString(delivery == MailStore.Delivery.MAILBOX_FULL
                                    ? mail.maxMessages() : mail.maxPerSender()));
                    switch (delivery) {
                        case SENT -> {
                            if (mail.sendCooldownSeconds() > 0) {
                                prune();
                                cooldowns.put(sender.id(), clock.millis() + mail.sendCooldownSeconds() * 1000L);
                            }
                            sender.send("mail-sent", "<green>Mail sent to <player>.</green>", values);
                            sender.delivered(recipient);
                        }
                        case MAILBOX_FULL -> sender.send("mail-full",
                                "<red><player>'s mailbox is full, so they cannot receive more mail yet.</red>", values);
                        case SENDER_LIMIT -> sender.send("mail-sender-limit",
                                "<red><player> already has <limit> message(s) from you. Wait until they clear some.</red>",
                                values);
                    }
                });
            });
        });
    }

    private CompletionStage<Void> clear(Sender sender, String which) {
        String choice = which.toLowerCase(Locale.ROOT);
        int number = choice.equals("all") || choice.equals("read") ? 0 : number(choice);
        if (number < 0 || (number == 0 && !choice.equals("all") && !choice.equals("read"))) {
            return usage(sender);
        }
        return store.mailbox(sender.id(), limits.get()).thenCompose(letters -> {
            if (letters.isEmpty()) {
                sender.send("mail-empty", "<gray>You have no mail.</gray>", Map.of());
                return done();
            }
            if (number > 0) {
                if (number > letters.size()) {
                    sender.send("mail-clear-missing", "<red>There is no mail message <number>.</red>",
                            Map.of("number", Integer.toString(number)));
                    return done();
                }
                return store.delete(sender.id(), List.of(letters.get(number - 1).id())).thenAccept(removed ->
                        sender.send("mail-deleted", "<green>Deleted mail message <number>.</green>",
                                Map.of("number", Integer.toString(number))));
            }
            List<UUID> selected = letters.stream().filter(letter -> choice.equals("all") || letter.read())
                    .map(MailStore.Letter::id).toList();
            return store.delete(sender.id(), selected).thenAccept(removed ->
                    sender.send("mail-cleared", "<green>Deleted <count> mail message(s).</green>",
                            Map.of("count", Integer.toString(removed))));
        });
    }

    private static CompletionStage<Void> usage(Sender sender) {
        sender.send("mail-usage", USAGE, Map.of());
        return done();
    }

    private static CompletionStage<Void> done() {
        return CompletableFuture.completedFuture(null);
    }

    /** Parses a positive number, returning -1 for anything else. */
    private static int number(String value) {
        if (value.isEmpty() || value.length() > 9 || !value.chars().allMatch(Character::isDigit)) {
            return -1;
        }
        return Integer.parseInt(value);
    }
}

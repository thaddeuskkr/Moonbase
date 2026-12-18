package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailCommandsTest {
    @TempDir Path directory;
    private final MutableClock clock = new MutableClock();
    private final UUID aliceId = UUID.randomUUID();
    private final UUID bobId = UUID.randomUUID();
    private final Map<String, UUID> known = Map.of("alice", aliceId, "bob", bobId);
    private final List<String> heard = new ArrayList<>();
    private final Set<String> granted = new java.util.HashSet<>();
    private final Set<UUID> refusing = new java.util.HashSet<>();
    private ZoneId timezone = ZoneId.of("UTC");
    private UtilitySettings.Mail limits = new UtilitySettings.Mail(3, 2, 30, 5);

    @Test
    void lettersReachOfflinePlayersAndAreMarkedReadOnceShown() throws Exception {
        var mail = commands(store());
        mail.execute(sender("Alice"), new String[]{"send", "bob", "see", "you", "at", "spawn"});
        assertEquals(List.of("Alice mail-sent limit=2 player=Bob", "Alice delivered Bob"), take());

        mail.joined(bobId, sender("Bob"));
        assertEquals(List.of("Bob mail-unread count=1"), take());

        clock.advance(Duration.ofMinutes(5));
        mail.execute(sender("Bob"), new String[0]);
        List<String> shown = take();
        assertEquals("Bob mail-header count=1 page=1 pages=1 unread=1", shown.getFirst());
        assertTrue(shown.get(1).startsWith("Bob mail-entry-unread age=5m 0s date=2026-12-10 00:00 message=see you at spawn"),
                shown::toString);

        mail.joined(bobId, sender("Bob"));
        assertEquals(List.of(), take());
        timezone = ZoneId.of("Asia/Singapore");
        mail.execute(sender("Bob"), new String[]{"read"});
        String reread = take().get(1);
        assertTrue(reread.startsWith("Bob mail-entry age=5m 0s date=2026-12-10 08:00"));
        assertTrue(reread.contains("timezone=Asia/Singapore"));
    }

    @Test
    void pendingSendReservesCooldownUntilStorageCompletes() throws Exception {
        var tasks = new java.util.ArrayDeque<Runnable>();
        var mail = commands(new FileMailStore(directory.resolve("queue.properties"), clock, tasks::add));
        mail.execute(sender("Alice"), new String[]{"send", "bob", "one"});
        clock.advance(Duration.ofSeconds(10));
        mail.execute(sender("Alice"), new String[]{"send", "bob", "two"});
        assertEquals(List.of("Alice mail-cooldown seconds=5"), take());
        while (!tasks.isEmpty()) tasks.remove().run();
        assertEquals(List.of("Alice mail-sent limit=2 player=Bob", "Alice delivered Bob"), take());
    }

    @Test
    void limitsCooldownsAndRecipientsAreChecked() throws Exception {
        var store = store();
        var mail = commands(store);
        mail.execute(sender("Alice"), new String[]{"send", "carol", "hi"});
        mail.execute(sender("Alice"), new String[]{"send", "alice", "hi"});
        mail.execute(sender("Alice"), new String[]{"send", "bob", "one"});
        mail.execute(sender("Alice"), new String[]{"send", "bob", "two"});
        assertEquals(List.of("Alice mail-unknown-player player=carol", "Alice mail-self",
                "Alice mail-sent limit=2 player=Bob", "Alice delivered Bob", "Alice mail-cooldown seconds=5"), take());

        granted.add("moonbase.bypass.mail_cooldown");
        mail.execute(sender("Alice"), new String[]{"send", "bob", "two"});
        mail.execute(sender("Alice"), new String[]{"send", "bob", "three"});
        assertEquals(List.of("Alice mail-sent limit=2 player=Bob", "Alice delivered Bob",
                "Alice mail-sender-limit limit=2 player=Bob"), take());

        var carol = UUID.randomUUID();
        assertEquals(MailStore.Delivery.SENT, store.send(new MailStore.Letter(UUID.randomUUID(), bobId, carol, "Carol",
                clock.instant(), "x", false), limits).toCompletableFuture().join());
        mail.execute(sender("Alice"), new String[]{"send", "bob", "four"});
        assertEquals(List.of("Alice mail-full limit=3 player=Bob"), take());

        refusing.add(bobId);
        mail.execute(sender("Alice"), new String[]{"send", "bob", "five"});
        assertEquals(List.of("Alice refused Bob"), take());
    }

    @Test
    void staleActionsNeverDeleteAnotherLetter() throws Exception {
        var store = store();
        var mail = commands(store);
        for (String text : List.of("first", "second", "third")) {
            clock.advance(Duration.ofSeconds(1));
            store.send(new MailStore.Letter(UUID.randomUUID(), bobId, aliceId, "Alice", clock.instant(), text, false),
                    new UtilitySettings.Mail(50, 50, 30, 0));
        }
        String id = store.mailbox(bobId, limits).toCompletableFuture().join().get(1).id().toString();
        mail.execute(sender("Bob"), new String[]{"read"});
        assertTrue(take().get(2).contains("reference=" + id));
        mail.execute(sender("Alice"), new String[]{"clear", id});
        mail.execute(sender("Bob"), new String[]{"clear", "1"});
        mail.execute(sender("Bob"), new String[]{"clear", id});
        mail.execute(sender("Bob"), new String[]{"clear", id});
        assertEquals(List.of("Alice mail-gone", "Bob mail-deleted number=1", "Bob mail-deleted-letter",
                "Bob mail-gone"), take());
        assertEquals(List.of("third"), texts(store));
    }

    @Test
    void clearingDeletesAllReadOrOneLetter() throws Exception {
        var store = store();
        for (String text : List.of("one", "two", "three")) {
            clock.advance(Duration.ofSeconds(1));
            store.send(new MailStore.Letter(UUID.randomUUID(), bobId, aliceId, "Alice", clock.instant(), text, false),
                    new UtilitySettings.Mail(50, 50, 30, 0));
        }
        var mail = commands(store);
        mail.execute(sender("Bob"), new String[]{"clear", "4"});
        mail.execute(sender("Bob"), new String[]{"clear", "2"});
        assertEquals(List.of("Bob mail-clear-missing number=4", "Bob mail-deleted number=2"), take());
        assertEquals(List.of("one", "three"), texts(store));

        store.markRead(bobId, List.of(store.mailbox(bobId, limits).toCompletableFuture().join().getFirst().id()));
        mail.execute(sender("Bob"), new String[]{"clear", "read"});
        assertEquals(List.of("three"), texts(store));
        mail.execute(sender("Bob"), new String[]{"clear"});
        mail.execute(sender("Bob"), new String[]{"clear"});
        assertEquals(List.of("Bob mail-cleared count=1", "Bob mail-cleared count=1", "Bob mail-empty", "Bob dashboard-compose"), take());
        mail.execute(sender("Bob"), new String[]{"clear", "nonsense"});
        assertEquals(List.of("Bob mail-usage"), take());
    }

    @Test
    void lettersSurviveARestartAndExpire() throws Exception {
        var file = directory.resolve("mail.properties");
        var first = new FileMailStore(file, clock, Runnable::run);
        first.send(new MailStore.Letter(UUID.randomUUID(), bobId, aliceId, "Alice", clock.instant(),
                "line = with: special\\characters #and=more", false), limits);
        clock.advance(Duration.ofDays(29));
        var restarted = new FileMailStore(file, clock, Runnable::run);
        var letters = restarted.mailbox(bobId, limits).toCompletableFuture().join();
        assertEquals(List.of("line = with: special\\characters #and=more"),
                letters.stream().map(MailStore.Letter::text).toList());
        assertEquals("Alice", letters.getFirst().senderName());
        assertEquals(1, restarted.unread(bobId, limits).toCompletableFuture().join());

        clock.advance(Duration.ofDays(2));
        assertEquals(0, restarted.unread(bobId, limits).toCompletableFuture().join());
        var forever = new UtilitySettings.Mail(3, 2, 0, 5);
        restarted.send(new MailStore.Letter(UUID.randomUUID(), bobId, aliceId, "Alice", clock.instant(), "kept",
                false), forever);
        clock.advance(Duration.ofDays(5000));
        assertEquals(1, restarted.unread(bobId, forever).toCompletableFuture().join());
    }

    @Test
    void readingPagesThroughAFullMailbox() throws Exception {
        var store = store();
        var roomy = new UtilitySettings.Mail(50, 50, 30, 0);
        for (int index = 1; index <= MailCommands.PAGE_SIZE + 2; index++) {
            clock.advance(Duration.ofSeconds(1));
            store.send(new MailStore.Letter(UUID.randomUUID(), bobId, aliceId, "Alice", clock.instant(),
                    "letter " + index, false), roomy);
        }
        limits = roomy;
        var mail = commands(store);
        mail.execute(sender("Bob"), new String[]{"read", "2"});
        List<String> second = take();
        assertEquals("Bob mail-header count=10 page=2 pages=2 unread=10", second.getFirst());
        assertEquals("Bob mail-clear-hint", second.getLast());
        assertEquals("Bob dashboard-previous prev=/mail read 1", second.get(3));
        assertEquals(5, second.size(), second::toString);
        mail.execute(sender("Bob"), new String[]{"read", "3"});
        assertEquals(List.of("Bob mail-page-missing page=3 pages=2"), take());
        assertEquals(8, store.unread(bobId, roomy).toCompletableFuture().join());
    }

    private List<String> texts(MailStore store) {
        return store.mailbox(bobId, limits).toCompletableFuture().join().stream().map(MailStore.Letter::text).toList();
    }

    private FileMailStore store() throws Exception {
        return new FileMailStore(directory.resolve(UUID.randomUUID() + ".properties"), clock, Runnable::run);
    }

    private MailCommands commands(MailStore store) {
        return new MailCommands(store, clock, () -> limits, () -> timezone, message -> {
            throw new AssertionError(message);
        });
    }

    private List<String> take() {
        var taken = List.copyOf(heard);
        heard.clear();
        return taken;
    }

    private MailCommands.Sender sender(String name) {
        UUID id = known.get(name.toLowerCase());
        return new MailCommands.Sender() {
            @Override public UUID id() { return id; }

            @Override public String name() { return name; }

            @Override public void send(String key, String fallback, Map<String, String> values) {
                var sorted = new java.util.TreeMap<>(values);
                StringBuilder line = new StringBuilder(name).append(' ').append(key);
                sorted.forEach((field, value) -> line.append(' ').append(field).append('=').append(value));
                heard.add(line.toString());
            }

            @Override public boolean allowed(String permission) { return granted.contains(permission); }

            @Override public CompletionStage<MailCommands.Recipient> find(String recipient) {
                UUID found = known.get(recipient.toLowerCase());
                String spelling = found == null ? null
                        : recipient.substring(0, 1).toUpperCase() + recipient.substring(1).toLowerCase();
                return CompletableFuture.completedFuture(found == null ? null
                        : new MailCommands.Recipient(found, spelling));
            }

            @Override public CompletionStage<Boolean> authorize(MailCommands.Recipient recipient, String text) {
                if (refusing.contains(recipient.id())) {
                    heard.add(name + " refused " + recipient.name());
                    return CompletableFuture.completedFuture(false);
                }
                return CompletableFuture.completedFuture(true);
            }

            @Override public void delivered(MailCommands.Recipient recipient) {
                heard.add(name + " delivered " + recipient.name());
            }
        };
    }

    private static final class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-12-10T00:00:00Z");

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }

        @Override public Instant instant() { return instant; }
    }
}

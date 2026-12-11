package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AnnouncementsTest {
    private static Announcements section(boolean random, Announcements.Entry... entries) {
        return new Announcements(true, 60, random, 1, "[P] ", "<prefix><message>", List.of(entries));
    }

    @Test
    void entriesUseTheirOwnPrefixAndFormatOrTheSections() {
        var section = new Announcements(true, 60, false, 1, "[P] ", "<gold><prefix><message></gold>", List.of());
        assertEquals("<gold>[P] hello</gold>", new Announcements.Entry("hello").render(section, "hello"));
        assertEquals("<gold>[Vote] hi</gold>",
                new Announcements.Entry("hi", "[Vote] ", null, Set.of()).render(section, "hi"));
        assertEquals("* hi", new Announcements.Entry("hi", null, "* <message>", Set.of()).render(section, "hi"));
        assertEquals(List.of("first", "", "third"), new Announcements.Entry("first\n\nthird\n").lines());
    }

    @Test
    void serversAreMatchedWithoutRegardToCase() {
        var entry = new Announcements.Entry("pvp", null, null, Set.of("Survival"));
        assertEquals(true, entry.reaches("survival"));
        assertEquals(false, entry.reaches("lobby"));
        assertEquals(false, entry.reaches(null));
        assertEquals(true, new Announcements.Entry("all").reaches(null));
    }

    @Test
    void invalidSettingsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new Announcements(true, 5, false, 1, "", "<message>", List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new Announcements(true, 60, false, 1, "", "<prefix>", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Announcements.Entry(" "));
        assertThrows(IllegalArgumentException.class, () -> Announcements.random("shuffled"));
        assertThrows(IllegalArgumentException.class,
                () -> section(false, new Announcements.Entry("x", null, "no message tag", Set.of())));
    }

    @Test
    void standalonePropertiesRoundTripInNumberOrder() throws Exception {
        var values = new Properties();
        values.setProperty("announcements.enabled", "true");
        values.setProperty("announcements.order", "random");
        values.setProperty("announcements.interval-seconds", "120");
        values.setProperty("announcements.message.10", "ten");
        values.setProperty("announcements.message.2", "two\nlines");
        values.setProperty("announcements.message.2.prefix", "[Two] ");
        values.setProperty("announcements.message.2.format", "<message>!");
        var read = Announcements.read(values);
        assertEquals(List.of("two\nlines", "ten"), read.messages().stream().map(Announcements.Entry::text).toList());
        assertEquals("[Two] ", read.messages().getFirst().prefix());
        assertEquals(true, read.random());
        assertEquals(120, read.intervalSeconds());

        var written = new Properties();
        read.write(written);
        assertEquals(read, Announcements.read(written));

        values.setProperty("announcements.message.first", "x");
        assertThrows(IllegalArgumentException.class, () -> Announcements.read(values));
        assertEquals(Announcements.DISABLED, Announcements.read(new Properties()));
    }

    @Test
    void backendSettingsCarryStandaloneAnnouncements() throws Exception {
        var announcements = section(false, new Announcements.Entry("hello"));
        var settings = new BackendSettings("prefix", true, Map.of(), Set.of(), UtilitySettings.DEFAULTS, announcements);
        assertEquals(announcements, BackendSettings.decode(settings.encode()).announcements());
        var linked = new BackendSettings("prefix", true, Map.of(), Set.of(), UtilitySettings.DEFAULTS);
        assertEquals(Announcements.DISABLED, BackendSettings.decode(linked.encode()).announcements());
    }

    @Test
    void sequentialOrderContinuesAfterTheLastAnnouncementAndSkipsIneligibleOnes() {
        var one = new Announcements.Entry("one");
        var two = new Announcements.Entry("two");
        var three = new Announcements.Entry("three");
        var section = section(false, one, two, three);
        var announcer = new Announcer();
        assertEquals(one, announcer.next(section, entry -> true));
        assertEquals(three, announcer.next(section, entry -> entry != two));
        assertEquals(one, announcer.next(section, entry -> true));
        assertNull(announcer.next(section, entry -> false));
        assertEquals(two, announcer.next(section, entry -> true));

        var changed = section(false, three, one);
        assertEquals(three, announcer.next(changed, entry -> true));
    }

    @Test
    void randomOrderNeverRepeatsWhileThereAreOthers() {
        var entries = List.of(new Announcements.Entry("a"), new Announcements.Entry("b"), new Announcements.Entry("c"));
        var section = section(true, entries.toArray(Announcements.Entry[]::new));
        var announcer = new Announcer(RandomGenerator.of("L64X128MixRandom"));
        Announcements.Entry last = null;
        var seen = new java.util.HashSet<Announcements.Entry>();
        for (int round = 0; round < 60; round++) {
            var next = announcer.next(section, entry -> true);
            assertNotEquals(last, next);
            seen.add(next);
            last = next;
        }
        assertEquals(Set.copyOf(entries), seen);
        var only = entries.getFirst();
        assertEquals(only, new Announcer().next(section(true, only), entry -> true));
    }

    @Test
    void standaloneAnnouncerWaitsForTheIntervalAndEnoughPlayers() {
        var now = new AtomicReference<>(Instant.parse("2026-12-10T00:00:00Z"));
        var clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        var players = new ArrayList<>(List.of("Alice"));
        var sent = new ArrayList<String>();
        var settings = new AtomicReference<>(new Announcements(true, 60, false, 2, "[P] ",
                "<prefix><message> (<online>)", List.of(new Announcements.Entry("hi <player>\nsecond"))));
        var announcer = new StandaloneAnnouncer<>(platform(players, sent), settings::get, clock);

        announcer.tick();
        now.set(now.get().plus(Duration.ofSeconds(60)));
        announcer.tick();
        assertEquals(List.of(), sent, "one player is below min-players");

        players.add("Bob");
        now.set(now.get().plus(Duration.ofSeconds(59)));
        announcer.tick();
        assertEquals(List.of(), sent);
        now.set(now.get().plus(Duration.ofSeconds(1)));
        announcer.tick();
        assertEquals(List.of("Alice: [P] hi <player> (<online>) {online=2, player=Alice, server=}",
                "Alice: [P] second (<online>) {online=2, player=Alice, server=}",
                "Bob: [P] hi <player> (<online>) {online=2, player=Bob, server=}",
                "Bob: [P] second (<online>) {online=2, player=Bob, server=}"), sent);

        sent.clear();
        settings.set(new Announcements(true, 10, false, 1, "", "<message>", settings.get().messages()));
        now.set(now.get().plus(Duration.ofSeconds(1)));
        announcer.tick();
        now.set(now.get().plus(Duration.ofSeconds(10)));
        announcer.tick();
        assertEquals(4, sent.size(), "a shorter interval applies from the next tick");

        sent.clear();
        settings.set(Announcements.DISABLED);
        now.set(now.get().plus(Duration.ofHours(1)));
        announcer.tick();
        assertEquals(List.of(), sent);
    }

    @SuppressWarnings("unchecked")
    private static UtilityCommands.Platform<String> platform(List<String> players, List<String> sent) {
        return (UtilityCommands.Platform<String>) Proxy.newProxyInstance(AnnouncementsTest.class.getClassLoader(),
                new Class<?>[]{UtilityCommands.Platform.class}, (ignored, method, args) -> switch (method.getName()) {
                    case "players" -> List.copyOf(players);
                    case "name" -> args[0];
                    case "message" -> {
                        sent.add(args[0] + ": " + args[1] + args[2] + " " + new java.util.TreeMap<>((Map<String, String>) args[3]));
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}

package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.AccessDecision;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.RouteDecision;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.core.model.SenderContext;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatRouterTest {
    private static final Instant NOW = Instant.parse("2026-07-20T10:00:00Z");
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    void buildsApprovedGlobalMessageWithoutParsingMiniMessageInput() throws Exception {
        ChatRouter router = router((sender, permission, bypassPermission, containsLink) ->
                CompletableFuture.completedFuture(AccessDecision.allow("<red>[Admin]</red> ", "")), 5);

        RouteDecision decision = router.routeChannel(sender(), "global", "<rainbow>Hello 👋</rainbow>")
                .toCompletableFuture().join();

        RouteDecision.Approved approved = assertInstanceOf(RouteDecision.Approved.class, decision);
        assertEquals(RouteKind.CHANNEL, approved.message().routeKind());
        assertEquals("<rainbow>Hello 👋</rainbow>", approved.message().content());
        assertEquals("<red>[Admin]</red> ", approved.message().senderPrefix());
    }

    @Test
    void deniesMutedPlayer() throws Exception {
        ChatRouter router = router((sender, permission, bypassPermission, containsLink) ->
                CompletableFuture.completedFuture(AccessDecision.deny(DenialReason.MUTED)), 5);

        RouteDecision.Denied denied = assertInstanceOf(RouteDecision.Denied.class,
                router.routeChannel(sender(), "global", "hello").toCompletableFuture().join());

        assertEquals(DenialReason.MUTED, denied.reason());
    }

    @Test
    void deniesChatUntilTheSendersCompleteStateIsReady() throws Exception {
        AtomicInteger authorizationCalls = new AtomicInteger();
        AccessController access = (sender, permission, bypassPermission, containsLink) -> {
            authorizationCalls.incrementAndGet();
            return CompletableFuture.completedFuture(AccessDecision.allow("", ""));
        };
        ChatStateProvider unavailable = new ChatStateProvider() {
            @Override
            public boolean ready(UUID playerId) {
                return false;
            }

            @Override
            public java.util.concurrent.CompletionStage<DirectState> directState(
                    UUID recipientId, UUID senderId, String defaultChannel) {
                throw new AssertionError("Direct state should not be read");
            }

            @Override
            public java.util.concurrent.CompletionStage<java.util.Optional<GroupState>> groupState(
                    UUID playerId) {
                throw new AssertionError("Group state should not be read");
            }
        };
        ChatRouter router = new ChatRouter(
                new ChannelRegistry(List.of(new ChannelDefinition(
                        "global", "Global", ChannelScope.GLOBAL,
                        "send", "receive", "bypass", List.of(), "<message>"))),
                access, unavailable, new ChatPolicy(256, 5, Duration.ofSeconds(5)),
                Clock.fixed(NOW, ZoneOffset.UTC), "bypass");

        RouteDecision.Denied denied = assertInstanceOf(RouteDecision.Denied.class,
                router.routeChannel(sender(), "global", "hello").toCompletableFuture().join());

        assertEquals(DenialReason.NOT_READY, denied.reason());
        assertEquals(0, authorizationCalls.get());
    }

    @Test
    void deniedMessagesDoNotSpendTheSendersLimit() throws Exception {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var router = router((sender, permission, bypass, link) -> CompletableFuture.completedFuture(
                switch (attempts.getAndIncrement()) {
                    case 0 -> AccessDecision.deny(DenialReason.MUTED);
                    case 1 -> AccessDecision.deny(DenialReason.NO_PERMISSION);
                    default -> AccessDecision.allow("", "");
                }), 1);
        assertInstanceOf(RouteDecision.Denied.class, router.routeDirect(sender(), BOB, "Bob", "hello")
                .toCompletableFuture().join());
        assertInstanceOf(RouteDecision.Denied.class, router.routeGroup(sender(), "hello").toCompletableFuture().join());
        assertInstanceOf(RouteDecision.Approved.class, router.routeChannel(sender(), "global", "hello")
                .toCompletableFuture().join());
    }

    @Test
    void privateGroupPasswordLimitIsPerPlayerAndExpires() {
        var repository = new InMemorySocialRepository();
        var group = repository.createGroup(ALICE, "Staff", GroupVisibility.PRIVATE, "correct-horse")
                .toCompletableFuture().join();
        for (int i = 0; i < 5; i++) {
            assertThrows(CompletionException.class,
                    () -> repository.joinGroup(BOB, "staff", "incorrect", false, NOW).toCompletableFuture().join());
        }
        var blocked = assertThrows(CompletionException.class,
                () -> repository.joinGroup(BOB, "staff", "correct-horse", false, NOW).toCompletableFuture().join());
        assertEquals(GroupFailure.PASSWORD_RATE_LIMITED, assertInstanceOf(GroupException.class, blocked.getCause()).failure());
        assertEquals(group, repository.joinGroup(UUID.randomUUID(), "staff", "correct-horse", false, NOW)
                .toCompletableFuture().join());
        assertEquals(group, repository.joinGroup(BOB, "staff", "correct-horse", false, NOW.plusSeconds(60))
                .toCompletableFuture().join());
    }

    @Test
    void slidingWindowExpiresIndividualAttemptsAtTheExactBoundary() {
        var limiter = new SlidingWindowRateLimiter(2, Duration.ofSeconds(5));
        assertTrue(limiter.tryAcquire(ALICE, NOW));
        assertTrue(limiter.tryAcquire(BOB, NOW));
        assertTrue(limiter.tryAcquire(ALICE, NOW.plusSeconds(2)));
        assertFalse(limiter.tryAcquire(ALICE, NOW.plusSeconds(4)));
        assertTrue(limiter.tryAcquire(ALICE, NOW.plusSeconds(5)));
        assertFalse(limiter.tryAcquire(ALICE, NOW.plusSeconds(5)));
        assertTrue(limiter.tryAcquire(ALICE, NOW.plusSeconds(7)));

        assertTrue(limiter.tryAcquire(BOB, NOW.plusSeconds(10)));
        assertTrue(limiter.tryAcquire(BOB, NOW.plusSeconds(9)));
        assertFalse(limiter.tryAcquire(BOB, NOW.plusSeconds(14)));
        assertTrue(limiter.tryAcquire(BOB, NOW.plusSeconds(15)));
    }

    @Test
    void rateLimitIsSharedAcrossRoutesAllowsBypassAndResetsAtDisconnect() throws Exception {
        var router = router((sender, permission, bypass, link) ->
                CompletableFuture.completedFuture(AccessDecision.allow("", "")), 1);
        var bypassing = new SenderContext(
                ALICE, "Alice", "survival", InetAddress.getLoopbackAddress(), Map.of(), true);

        assertInstanceOf(RouteDecision.Approved.class,
                router.routeLinkedDirect(sender(), BOB, "Bob", "first").toCompletableFuture().join());
        var denied = assertInstanceOf(RouteDecision.Denied.class,
                router.routeChannel(sender(), "global", "second").toCompletableFuture().join());
        assertEquals(DenialReason.RATE_LIMITED, denied.reason());
        assertInstanceOf(RouteDecision.Approved.class,
                router.routeChannel(bypassing, "global", "bypass").toCompletableFuture().join());
        router.remove(ALICE);
        assertInstanceOf(RouteDecision.Approved.class,
                router.routeChannel(sender(), "global", "after reconnect").toCompletableFuture().join());
    }

    @Test
    void channelAliasesResolveToCanonicalChannel() {
        ChannelDefinition channel = new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL, "send", "receive", "bypass",
                List.of("g"), "<message>");
        ChannelRegistry registry = new ChannelRegistry(List.of(channel));

        assertEquals(channel, registry.find("g").orElseThrow());
        assertEquals(channel, registry.find("GLOBAL").orElseThrow());
    }

    @Test
    void targetsEveryGroupMember() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository();
        var group = repository.createGroup(ALICE, "Builders", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.invite(group.id(), ALICE, BOB, NOW.plusSeconds(60)).toCompletableFuture().join();
        repository.acceptInvite(BOB, "builders", NOW).toCompletableFuture().join();
        ChatRouter router = router(repository, (sender, permission, bypassPermission, containsLink) ->
                CompletableFuture.completedFuture(AccessDecision.allow("", "")), 5);

        RouteDecision.Approved approved = assertInstanceOf(RouteDecision.Approved.class,
                router.routeGroup(sender(), "ready?").toCompletableFuture().join());

        assertEquals(RouteKind.GROUP, approved.message().routeKind());
        assertEquals(2, approved.message().recipients().size());
        assertTrue(approved.message().recipients().containsAll(List.of(ALICE, BOB)));
    }

    @Test
    void namedGroupRoutingKeepsItsDestinationDuringAuthorization() throws Exception {
        var repository = new InMemorySocialRepository();
        var first = repository.createGroup(ALICE, "Friends", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        var second = repository.createGroup(ALICE, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        repository.joinGroup(BOB, "Friends", null, false, NOW).toCompletableFuture().join();
        var permission = new CompletableFuture<AccessDecision>();
        var router = router(repository, (sender, name, bypass, links) -> permission, 5);
        var pending = router.routeGroup(sender(), first.id(), "private");
        repository.selectGroup(ALICE, second.id(), false).toCompletableFuture().join();
        permission.complete(AccessDecision.allow("", ""));
        var approved = assertInstanceOf(RouteDecision.Approved.class, pending.toCompletableFuture().join());
        assertEquals(first.id().toString(), approved.message().routeId());
        assertTrue(approved.message().recipients().contains(BOB));
        assertInstanceOf(RouteDecision.Denied.class, router.routeGroup(sender(), UUID.randomUUID(), "outside")
                .toCompletableFuture().join());
    }

    @Test
    void honorsRecipientIgnoreListForDirectMessages() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository();
        repository.setIgnoring(BOB, ALICE, true).toCompletableFuture().join();
        ChatRouter router = router(repository, (sender, permission, bypassPermission, containsLink) ->
                CompletableFuture.completedFuture(AccessDecision.allow("", "")), 5);

        RouteDecision.Denied denied = assertInstanceOf(RouteDecision.Denied.class,
                router.routeDirect(sender(), BOB, "Bob", "hello").toCompletableFuture().join());

        assertEquals(DenialReason.IGNORED, denied.reason());
    }

    @Test
    void groupNamesAreUniqueCaseInsensitively() {
        InMemorySocialRepository repository = new InMemorySocialRepository();
        repository.createGroup(ALICE, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();

        CompletionException error = assertThrows(CompletionException.class, () -> repository
                .createGroup(BOB, "builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join());

        GroupException groupError = assertInstanceOf(GroupException.class, error.getCause());
        assertEquals(GroupFailure.NAME_TAKEN, groupError.failure());
    }

    @Test
    void publicGroupCanBeJoinedByName() {
        InMemorySocialRepository repository = new InMemorySocialRepository();
        repository.createGroup(ALICE, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();

        var joined = repository.joinGroup(BOB, "BUILDERS", null, false, NOW).toCompletableFuture().join();

        assertEquals("builders", joined.normalizedName());
        assertTrue(repository.groupForMember(BOB).toCompletableFuture().join().isPresent());
    }

    @Test
    void privateGroupAcceptsPasswordWithoutPersistingPlaintext() {
        InMemorySocialRepository repository = new InMemorySocialRepository();
        var group = repository.createGroup(ALICE, "Staff", GroupVisibility.PRIVATE, "correct-horse")
                .toCompletableFuture().join();

        assertTrue(group.passwordProtected());
        CompletionException error = assertThrows(CompletionException.class, () -> repository
                .joinGroup(BOB, "staff", "wrong-password", false, NOW).toCompletableFuture().join());
        assertEquals(GroupFailure.INVALID_PASSWORD,
                assertInstanceOf(GroupException.class, error.getCause()).failure());

        assertEquals(group.id(), repository.joinGroup(BOB, "staff", "correct-horse", false, NOW)
                .toCompletableFuture().join().id());
    }

    @Test
    void invitationAndAdminBypassPrivatePassword() {
        InMemorySocialRepository invitedRepository = new InMemorySocialRepository();
        var invitedGroup = invitedRepository.createGroup(
                ALICE, "InviteOnly", GroupVisibility.PRIVATE, "secret-value")
                .toCompletableFuture().join();
        invitedRepository.invite(invitedGroup.id(), ALICE, BOB, NOW.plusSeconds(60))
                .toCompletableFuture().join();

        assertEquals(invitedGroup.id(), invitedRepository.acceptInvite(BOB, "inviteonly", NOW)
                .toCompletableFuture().join().id());

        InMemorySocialRepository adminRepository = new InMemorySocialRepository();
        var adminGroup = adminRepository.createGroup(
                ALICE, "AdminOnly", GroupVisibility.PRIVATE, "secret-value")
                .toCompletableFuture().join();
        assertEquals(adminGroup.id(), adminRepository.joinGroup(BOB, "adminonly", null, true, NOW)
                .toCompletableFuture().join().id());
        assertFalse(adminRepository.listGroups(false).toCompletableFuture().join().contains(adminGroup));
    }

    private static ChatRouter router(AccessController accessController, int rateLimit) throws Exception {
        return router(new InMemorySocialRepository(), accessController, rateLimit);
    }

    private static ChatRouter router(
            SocialRepository repository,
            AccessController accessController,
            int rateLimit
    ) throws Exception {
        return new ChatRouter(
                new ChannelRegistry(List.of(new ChannelDefinition(
                        "global", "Global", ChannelScope.GLOBAL,
                        "moonbase.channel.global.send", "moonbase.channel.global.receive",
                        "moonbase.bypass.channel_restrictions", List.of("g"), "<message>"))),
                accessController,
                repository,
                new ChatPolicy(256, rateLimit, Duration.ofSeconds(5)),
                Clock.fixed(NOW, ZoneOffset.UTC),
                "moonbase.bypass.channel_restrictions");
    }

    private static SenderContext sender() throws Exception {
        return new SenderContext(
                ALICE, "Alice", "survival", InetAddress.getLoopbackAddress(), Map.of(), false);
    }
}

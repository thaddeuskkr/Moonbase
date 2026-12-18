package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Friendship changes and their side effects are identical for typed commands and native clicks. */
record FriendActions(UUID actor, SocialRepository repository, SettingsPanel.Controls controls) {
    static final String UNAVAILABLE = "That option is no longer available.";

    CompletionStage<String> trust(UUID other, boolean enable) {
        if (!controls.available("friends") || !controls.canOpen("teleport") || !controls.available("tpauto")) {
            return CompletableFuture.completedFuture(UNAVAILABLE);
        }
        var trusted = controls.trusted();
        if (enable && !trusted.contains(other) && trusted.size() >= TeleportPreferences.MAX_TRUSTED) {
            return CompletableFuture.completedFuture("Turn off auto-accept for another player first.");
        }
        return repository.friends(actor, other).thenCompose(friends -> {
            if (!friends) return CompletableFuture.completedFuture(UNAVAILABLE);
            return controls.trust(other, enable).thenCompose(unused -> {
                // A removal can finish while the grant is being saved.
                if (!enable) return CompletableFuture.completedFuture(null);
                return repository.friends(actor, other).thenCompose(stillFriends -> stillFriends
                        ? CompletableFuture.completedFuture(null) : controls.trust(other, false).thenApply(v -> UNAVAILABLE));
            });
        });
    }

    CompletionStage<String> change(UUID other, Friendship action) {
        if (!controls.available("friends")) return CompletableFuture.completedFuture(UNAVAILABLE);
        return repository.friendship(actor, other, action).thenCompose(result -> {
            if (result == Friendship.Result.CHANGED) {
                controls.friendChanged(other, action);
                if (action == Friendship.REMOVE) {
                    // Revoke both directions, even when the other player is offline.
                    return controls.clearFriendTrust(other).thenApply(unused -> "Friend removed.");
                }
            }
            String message = switch (result) {
                case UNAVAILABLE -> "That request is no longer available.";
                case ALREADY_FRIENDS -> "You are already friends.";
                case PENDING -> "A request is already pending. Check your requests.";
                case FULL -> "One of the friend or request lists is full.";
                case CHANGED -> switch (action) {
                    case REQUEST -> "Friend request sent.";
                    case ACCEPT -> "Friend request accepted.";
                    case DECLINE -> "Friend request declined.";
                    case CANCEL -> "Friend request cancelled.";
                    case REMOVE -> "Friend removed.";
                    case FORGET -> "Contact removed.";
                };
            };
            return CompletableFuture.completedFuture(message);
        });
    }
}

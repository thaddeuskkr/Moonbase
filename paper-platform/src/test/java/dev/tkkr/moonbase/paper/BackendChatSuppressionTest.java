package dev.tkkr.moonbase.paper;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.chat.SignedMessage;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

class BackendChatSuppressionTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nativeChatStaysCancelledRegardlessOfUpstreamDecision(boolean alreadyCancelled) throws Exception {
        MoonbasePaperPlugin plugin = mock(MoonbasePaperPlugin.class, CALLS_REAL_METHODS);
        var backend = mock(dev.tkkr.moonbase.link.BackendLink.class);
        org.mockito.Mockito.when(backend.networked()).thenReturn(true);
        var field = MoonbasePaperPlugin.class.getDeclaredField("link");
        field.setAccessible(true);
        field.set(plugin, backend);
        Player sender = mock(Player.class);
        Component content = Component.text("repeated chat");
        SignedMessage signed = SignedMessage.system("repeated chat", content);
        EventHandler registration = MoonbasePaperPlugin.class
                .getMethod("suppressBackendChat", AsyncChatEvent.class).getAnnotation(EventHandler.class);
        assertEquals(EventPriority.HIGHEST, registration.priority());
        assertFalse(registration.ignoreCancelled());

        for (int i = 0; i < 100; i++) {
            AsyncChatEvent event = new AsyncChatEvent(true, sender, new HashSet<>(),
                    ChatRenderer.defaultRenderer(), content, content, signed);
            event.setCancelled(alreadyCancelled);

            plugin.suppressBackendChat(event);

            assertTrue(event.isCancelled());
            assertSame(signed, event.signedMessage());
            assertSame(content, event.message());
        }
    }
}

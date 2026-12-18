package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.utility.StandaloneChat;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/** Paper logs a command before the command handler runs. Use a one-shot callback instead. */
record GroupPasswordDialog(MoonbasePaperPlugin plugin) implements StandaloneChat.PasswordPrompt<Player> {
    @Override
    public void open(Player sender, String title, Consumer<String> submitted) {
        var input = DialogInput.text("password", Component.text("Group password (visible, 4–64 characters)"))
                .maxLength(64).build();
        var submit = DialogAction.customClick((response, audience) -> {
            if (audience == sender && plugin.isEnabled()) {
                String password = response.getText("password");
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (sender.isOnline() && plugin.getServer().getPlayer(sender.getUniqueId()) == sender) {
                        submitted.accept(password);
                    }
                });
            }
        }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(2)).build());
        sender.showDialog(Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text(title)).inputs(List.of(input)).canCloseWithEscape(true).build())
                .type(DialogType.confirmation(
                        ActionButton.create(Component.text("Confirm"), Component.text("Submit this group password."), 120, submit),
                        ActionButton.create(Component.text("Cancel"), Component.text("Close without submitting."), 120, null)))));
    }
}

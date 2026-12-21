package dev.tkkr.moonbase.paper;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;

/** Map just the vanilla dialog fields emitted by DialogPage to Paper's public builders. */
final class PaperDialogs {
    private PaperDialogs() {}

    static void show(Player player, String json) {
        var page = JsonParser.parseString(json).getAsJsonObject();
        var base = DialogBase.builder(display(page.get("title")))
                .pause(false).afterAction(DialogBase.DialogAfterAction.NONE)
                .body(page.getAsJsonArray("body").asList().stream().map(line -> DialogBody.plainMessage(
                        display(line.getAsJsonObject().get("contents")), 310)).toList())
                .inputs(page.getAsJsonArray("inputs").asList().stream().map(PaperDialogs::input).toList()).build();
        var type = DialogType.multiAction(page.getAsJsonArray("actions").asList().stream()
                .map(PaperDialogs::button).toList(), page.has("exit_action") ? button(page.get("exit_action")) : null,
                page.get("columns").getAsInt());
        player.showDialog(Dialog.create(factory -> factory.empty().base(base).type(type)));
    }

    private static ActionButton button(JsonElement element) {
        var button = element.getAsJsonObject();
        JsonObject action = button.getAsJsonObject("action");
        DialogAction click = action == null ? null : DialogAction.customClick(Key.key(action.get("id").getAsString()), null);
        Component text = display(button.get("label"));
        Component tooltip = button.has("tooltip") ? Component.text(button.get("tooltip").getAsString()) : null;
        return ActionButton.create(text, tooltip, button.get("width").getAsInt(), click);
    }

    private static Component display(JsonElement value) {
        return value.isJsonPrimitive() ? Component.text(value.getAsString())
                : GsonComponentSerializer.gson().deserialize(value.toString());
    }

    private static DialogInput input(JsonElement element) {
        var input = element.getAsJsonObject();
        var label = Component.text(input.get("label").getAsString());
        String key = input.get("key").getAsString();
        return switch (input.get("type").getAsString()) {
            case "minecraft:text" -> DialogInput.text(key, 260, label, true,
                    input.has("initial") ? input.get("initial").getAsString() : "", input.get("max_length").getAsInt(), null);
            case "minecraft:number_range" -> DialogInput.numberRange(key, label,
                    input.get("start").getAsFloat(), input.get("end").getAsFloat())
                    .width(260).initial(input.get("initial").getAsFloat()).step(input.get("step").getAsFloat()).build();
            case "minecraft:single_option" -> DialogInput.singleOption(key, 260,
                    input.getAsJsonArray("options").asList().stream().map(JsonElement::getAsJsonObject)
                            .map(o -> OptionEntry.create(o.get("id").getAsString(), display(o.getAsJsonObject("display")),
                                    o.get("initial").getAsBoolean())).toList(), label, true);
            default -> throw new IllegalArgumentException("Unsupported dialog input");
        };
    }
}

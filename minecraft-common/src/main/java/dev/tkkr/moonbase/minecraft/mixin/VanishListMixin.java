package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.ListPlayersCommand;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.function.Function;

@Mixin(ListPlayersCommand.class)
abstract class VanishListMixin {
    /** Leaves vanished players out of vanilla's {@code /list} for players who cannot see them. */
    @Redirect(method = "format", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;"))
    private static List<ServerPlayer> moonbase$visiblePlayers(PlayerList list, CommandSourceStack source,
            Function<ServerPlayer, ?> formatter) {
        ServerPlayer viewer = source.getPlayer();
        return viewer == null ? list.getPlayers() : List.copyOf(MinecraftVanish.visiblePlayers(viewer, list.getPlayers()));
    }
}

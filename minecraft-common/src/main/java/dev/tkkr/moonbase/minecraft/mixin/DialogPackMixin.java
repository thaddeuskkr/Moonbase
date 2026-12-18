package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.utility.DialogPack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

@Mixin(FolderRepositorySource.class)
abstract class DialogPackMixin {
    @Shadow @Final private PackType packType;
    @Shadow @Final private Path folder;

    @Inject(method = "loadPacks", at = @At("TAIL"))
    private void moonbase$menu(Consumer<Pack> packs, CallbackInfo callback) {
        if (packType != PackType.SERVER_DATA || !folder.endsWith("datapacks")) return;
        var logger = org.slf4j.LoggerFactory.getLogger("Moonbase");
        try {
            var directory = DialogPack.discover(Path.of("config", "moonbase"), new MoonbaseLog(logger::info, logger::warn));
            if (directory == null) return;
            var info = new PackLocationInfo("moonbase:settings", Component.literal("Moonbase"), PackSource.BUILT_IN, Optional.empty());
            var pack = Pack.readMetaAndCreate(info, new PathPackResources.PathResourcesSupplier(directory), packType,
                    new PackSelectionConfig(true, Pack.Position.BOTTOM, false));
            if (pack != null) packs.accept(pack);
        } catch (IOException | RuntimeException error) {
            logger.warn("Could not register the Moonbase pause menu", error);
        }
    }
}

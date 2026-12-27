package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.CommandDispatcher;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.utility.Alert;
import dev.tkkr.moonbase.utility.Gameplay;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.utility.UtilityCommands.Movement;
import dev.tkkr.moonbase.utility.PlayerStats;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.CommandTree;
import dev.tkkr.moonbase.utility.StandaloneChat;
import dev.tkkr.moonbase.utility.ChatCommandNames;
import dev.tkkr.moonbase.utility.UtilityCommands.Position;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import dev.tkkr.moonbase.utility.UtilityDefaults;
import dev.tkkr.moonbase.utility.UtilityArguments;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.util.Tristate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.stats.Stats;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class MinecraftUtilities implements UtilityCommands.Platform<ServerPlayer>, AutoCloseable {
    private static MinecraftUtilities runtime;

    public static dev.tkkr.moonbase.utility.SignEditor<ServerPlayer> signs() {
        return runtime == null ? null : runtime.commands.signs;
    }
    private Runnable unregisterTab = () -> { };
    /** Whether parse contexts carry the command source, as Moonbase's command mixins arrange on Forge and NeoForge. */
    private static volatile boolean sourceContexts;
    private java.util.function.Function<Class<?>, java.util.Collection<String>> modsOf;
    private java.util.function.BiPredicate<ServerPlayer, BlockHitResult> mayUseBlock;
    private final MinecraftServer server;
    private final BackendLink link;
    private java.util.function.BiConsumer<ServerPlayer, byte[]> sendAction;
    private final UtilityCommands<ServerPlayer> commands;
    private final StandaloneChat<ServerPlayer> chat;
    private final java.util.concurrent.ScheduledExecutorService checkpoints;

    private MinecraftUtilities(MinecraftServer server, Path directory, BackendLink link,
                               java.util.function.Consumer<String> logger) throws IOException {
        this.server = server;
        this.link = link;
        commands = new UtilityCommands<>(this, link::settings, directory, link.networked(), Clock.systemUTC(), logger);
        chat = link.networked() ? null
                : new StandaloneChat<>(this, link, directory, Clock.systemUTC(), logger, commands::known, commands);
        checkpoints = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task ->
                Thread.ofPlatform().name("Moonbase activity checkpoint").daemon().unstarted(task));
        checkpoints.scheduleWithFixedDelay(() -> server.execute(() -> {
            if (runtime == this) commands.gameplayTick();
        }), 500, 500, java.util.concurrent.TimeUnit.MILLISECONDS);
        checkpoints.scheduleWithFixedDelay(() -> server.execute(() -> {
            if (runtime == this) {
                commands.samplePlayers((player, sample) -> sendAction.accept(player, SignedInput.presence(player, sample)));
            }
        }), 1, 3, java.util.concurrent.TimeUnit.SECONDS);
        if (!link.networked()) {
            checkpoints.scheduleWithFixedDelay(() -> {
                commands.checkpointActivity();
                chat.checkpoint();
            }, 30, 30, java.util.concurrent.TimeUnit.SECONDS);
            var announcer = new dev.tkkr.moonbase.utility.StandaloneAnnouncer<>(this,
                    () -> link.settings().announcements(), Clock.systemUTC());
            checkpoints.scheduleWithFixedDelay(() -> server.execute(() -> {
                if (runtime == this) {
                    announcer.tick();
                    chat.tickAlert();
                }
            }), 1, 1, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /**
     * Starts Moonbase on a mod-loader server. {@code platform} names the loader, and {@code modVersion} returns the
     * version of the loaded mod with an ID, or null when none is loaded, for the compatibility report.
     * {@code modsOf} returns the IDs of the mods that a class belongs to, for {@code command-restrictions}.
     */
    public static void start(MinecraftServer server, org.slf4j.Logger logger, String platform,
                             java.util.function.Function<String, String> modVersion,
                             java.util.function.Function<Class<?>, java.util.Collection<String>> modsOf,
                             java.util.function.BiConsumer<ServerPlayer, byte[]> sendAction,
                             java.util.function.BiPredicate<ServerPlayer, BlockHitResult> mayUseBlock) {
        Path directory = Path.of("config", "moonbase");
        sourceContexts = !platform.equals("fabric");
        BackendLink link = null;
        try {
            link = BackendLink.start(directory, new MoonbaseLog(logger::info, logger::warn));
            if (link.networked()) {
                link.report(MinecraftCompatibility.report(server, platform, modVersion));
            }
            runtime = new MinecraftUtilities(server, directory, link, logger::warn);
            runtime.modsOf = modsOf;
            runtime.sendAction = sendAction;
            runtime.mayUseBlock = mayUseBlock;
            PlasmoVoiceVanish.start(logger);
            if (!link.networked() && modVersion.apply("tab") != null) {
                // TAB also initializes in the server-starting event. Its listener may follow Moonbase's.
                MinecraftUtilities game = runtime;
                game.schedule(1000, () -> {
                    if (runtime == game) {
                        game.unregisterTab = dev.tkkr.moonbase.utility.TabAfk.register(game.commands::away, logger::warn);
                    }
                });
            }
        } catch (IOException | RuntimeException error) {
            if (link != null) {
                link.close();
            }
            throw new IllegalStateException("Could not initialize Moonbase backend utilities", error);
        }
    }

    public static void stop() {
        PlasmoVoiceVanish.stop();
        if (runtime != null) {
            runtime.close();
            runtime = null;
        }
    }

    /** Reports whether players with the join-vanished permission join this server vanished. */
    static boolean joinsVanished() {
        return runtime != null && runtime.commands.joinsVanished();
    }

    /** Reports whether arriving players stay hidden until the proxy says whether they are vanished. */
    static boolean holdsArrivals() {
        return runtime != null && runtime.link.holdsArrivals();
    }

    /** Runs {@code task} on the server thread after {@code millis} milliseconds, while Moonbase is running. */
    static void later(long millis, Runnable task) {
        if (runtime != null) {
            runtime.schedule(millis, task);
        }
    }

    @Override
    public void mentionSound(ServerPlayer player) {
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING, net.minecraft.sounds.SoundSource.PLAYERS,
                player.getX(), player.getY(), player.getZ(), 1f, 1f, System.nanoTime()));
    }

    static Set<UUID> friendPresence(UUID subject, String name, boolean joined) {
        var game = runtime;
        return game == null || game.chat == null ? Set.of() : game.chat.friendPresence(subject, name, joined);
    }

    public static boolean receives(ServerPlayer player, String key) {
        var game = runtime;
        if (game == null) {
            return true;
        }
        return game.chat == null ? game.commands.receives(player.getUUID(), key) : game.chat.receives(player.getUUID(), key);
    }

    public static void joined(ServerPlayer player) {
        if (runtime != null) {
            runtime.commands.connected(player);
            if (runtime.commands.joinsVanished() && MinecraftVanish.hidden(player)) {
                runtime.commands.joinedVanished(player);
            }
            if (runtime.chat != null) {
                runtime.chat.joined(player);
            }
        }
    }

    public static Position capturePosition(ServerPlayer player) {
        return runtime == null ? null : runtime.position(player);
    }

    public static void rememberTeleport(ServerPlayer player, Position original) {
        if (runtime != null && original != null && !original.equals(runtime.position(player))) {
            runtime.commands.recordPrevious(player, original);
        }
    }

    static void publicAdvancement(ServerPlayer player, Component message) {
        if (runtime != null && player != null && runtime.link.settings().relayAdvancements()
                && !MinecraftVanish.concealed(player.getUUID())) {
            runtime.sendAction.accept(player, SignedInput.advancement(player, message.getString()));
        }
    }

    public static void publicDeath(ServerPlayer victim, Component message) {
        if (runtime != null && runtime.link.settings().relayDeaths()
                && !MinecraftVanish.concealed(victim.getUUID()) && MinecraftVanish.hiddenNamed(message).isEmpty()) {
            runtime.sendAction.accept(victim, SignedInput.death(victim, message.getString()));
        }
    }

    public static boolean combatBlocked(ServerPlayer player) {
        return runtime != null && runtime.commands.combatBlocked(player);
    }

    public static void combatHit(ServerPlayer attacker, ServerPlayer victim) {
        if (runtime != null && attacker.isAlive()) runtime.commands.combatHit(attacker, victim);
    }

    public static void combatLogout(ServerPlayer player) {
        if (player.getVehicle() instanceof Seat seat) seat.discard();
        if (runtime != null && runtime.server.isRunning() && !runtime.server.isStopped() && player.isAlive()) {
            runtime.commands.combatLogout(player);
        }
    }

    public static void died(ServerPlayer player) {
        if (runtime != null) {
            runtime.commands.died(player);
        }
    }

    public static void disconnect(ServerPlayer player) {
        try {
            SignedInput.disconnect(player.getUUID());
            if (runtime != null) {
                runtime.commands.disconnected(player);
                for (var bar : runtime.alertBars.values()) bar.removePlayer(player);
                if (runtime.chat != null) {
                    runtime.chat.disconnected(player);
                }
            }
        } finally {
            PlayerEnvironment.forget(player);
            MinecraftVanish.disconnected(player);
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        register(dispatcher, CommandChecks::wrap, CommandArguments.greedyString());
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                java.util.function.UnaryOperator<java.util.function.Predicate<CommandSourceStack>> wrap,
                                com.mojang.brigadier.arguments.ArgumentType<String> greedy) {
        register(dispatcher, wrap, greedy, BackendLink.configured());
    }

    /**
     * Registers every backend command. {@code greedy} is the platform's rest-of-line string type and {@code wrap}
     * adapts each node requirement to the platform.
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                java.util.function.UnaryOperator<java.util.function.Predicate<CommandSourceStack>> wrap,
                                com.mojang.brigadier.arguments.ArgumentType<String> greedy,
                                boolean linked) {
        var arguments = arguments(greedy);
        VanillaOverrides.namespace(dispatcher, linked, wrap);
        for (String name : UtilityCommands.backendCommands(linked)) {
            registerCommand(dispatcher, wrap, arguments, name, "moonbase:" + name);
            if (dispatcher.getRoot().getChild(name) == null) {
                registerCommand(dispatcher, wrap, arguments, name, name);
            } else if (!linked && VanillaOverrides.CHAT.contains(name)) {
                VanillaOverrides.replace(dispatcher, name, wrap, arguments, MinecraftUtilities::chatAvailable,
                        values(name), (player, command, args) -> {
                            runtime.chat.execute(player, command, args, UtilityCommands.COMMANDS);
                            return 1;
                        });
            } else if (VanillaOverrides.NAMES.contains(name)) {
                VanillaOverrides.replace(dispatcher, name, wrap, arguments, MinecraftUtilities::overrides,
                        values(name),
                        (player, command, args) -> {
                            runtime.commands.execute(player, command, args);
                            return 1;
                        });
            }
        }
        if (!linked) {
            // Velocity runs a linked network's aliases. Vanilla's /reload registers these again.
            for (var alias : standaloneAliases().all()) {
                // Merging into another command's node would keep its requirement, so that command keeps its name.
                if (dispatcher.getRoot().getChild(alias.name()) == null) {
                    registerAlias(dispatcher, wrap, arguments, alias, alias.name());
                }
                registerAlias(dispatcher, wrap, arguments, alias, "moonbase:" + alias.name());
            }
        }
    }

    /** The standalone aliases, read from {@code config.yml} when commands register before Moonbase starts. */
    private static dev.tkkr.moonbase.utility.CommandAliases standaloneAliases() {
        MinecraftUtilities game = runtime;
        if (game != null) {
            return game.link.settings().aliases();
        }
        try {
            return UtilityDefaults.standalone(Path.of("config", "moonbase")).aliases();
        } catch (IOException | RuntimeException invalid) {
            // Moonbase reports the invalid file when it starts.
            return dev.tkkr.moonbase.utility.CommandAliases.NONE;
        }
    }

    /**
     * A standalone {@code command-aliases} entry. The player runs its expanded command as if they typed it, after the
     * same {@code command-restrictions} check a typed command gets.
     */
    private static void registerAlias(CommandDispatcher<CommandSourceStack> dispatcher,
                                      java.util.function.UnaryOperator<java.util.function.Predicate<CommandSourceStack>> wrap,
                                      CommandTree.Arguments<CommandSourceStack> arguments,
                                      dev.tkkr.moonbase.utility.CommandAliases.Alias alias, String label) {
        String name = alias.name();
        com.mojang.brigadier.Command<CommandSourceStack> executor = context -> {
            MinecraftUtilities game = runtime;
            if (game != null && context.getSource().getEntity() instanceof ServerPlayer player) {
                dev.tkkr.moonbase.utility.CommandAliases.run(game, game.link.settings(), player, name,
                        CommandTree.rest(context), command -> {
                            if (!refuseCommand(player, command)) {
                                game.command(player, command);
                            }
                        });
            }
            return 1;
        };
        var literal = Commands.literal(label)
                .requires(wrap.apply(source -> source.getEntity() instanceof ServerPlayer player && runtime != null
                        && runtime.link.settings().aliases().get(name).map(current -> current.permission() == null
                        || runtime.allowed(player, current.permission())).orElse(false)))
                .executes(executor);
        dev.tkkr.moonbase.utility.CommandAliases.attach(literal, alias, arguments, executor, (source, prefix) -> {
            MinecraftUtilities game = runtime;
            return game != null && source.getEntity() instanceof ServerPlayer player
                    ? game.players().stream().filter(other -> game.canSee(player, other)).map(game::name).toList()
                    : List.of();
        });
        dispatcher.register(literal);
    }

    /**
     * Reads every slot but the last with the game profile argument, which the client accepts for any word without
     * spaces, so {@code *}, {@code @s}, namespaced IDs, and relative coordinates all parse.
     */
    private static CommandTree.Arguments<CommandSourceStack> arguments(
            com.mojang.brigadier.arguments.ArgumentType<String> greedy) {
        return new CommandTree.Arguments<>() {
            @Override
            public com.mojang.brigadier.arguments.ArgumentType<?> word(CommandSyntax.Slot slot) {
                return net.minecraft.commands.arguments.GameProfileArgument.gameProfile();
            }

            @Override
            public com.mojang.brigadier.arguments.ArgumentType<?> greedy() {
                return greedy;
            }

            @Override
            public com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> suggestions(
                    java.util.function.BiFunction<CommandSourceStack, com.mojang.brigadier.suggestion.SuggestionsBuilder,
                            java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>> provider) {
                return ServerSuggestions.of(provider);
            }
        };
    }

    /** Reports whether {@code player} gets Moonbase's version of the vanilla command {@code name} on this server. */
    private static boolean overrides(ServerPlayer player, String name) {
        MinecraftUtilities game = runtime;
        return game != null && game.link.settings().overrides(name)
                && game.allowed(player, "moonbase.command." + UtilityCommands.canonical(name));
    }

    private static boolean chatAvailable(ServerPlayer player, String name) {
        MinecraftUtilities game = runtime;
        return game != null && game.chat != null && game.link.settings().available(name) && game.chat.canRun(player, name);
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher,
                                        java.util.function.UnaryOperator<java.util.function.Predicate<CommandSourceStack>> wrap,
                                        CommandTree.Arguments<CommandSourceStack> arguments, String name, String label) {
        var literal = Commands.literal(label)
                .requires(wrap.apply(source -> source.getEntity() instanceof ServerPlayer player && runtime != null
                        && runtime.link.settings().available(name) && (ChatCommandNames.COMMANDS.contains(name)
                        ? chatAvailable(player, name)
                        : runtime.allowed(player, "moonbase.command." + UtilityCommands.canonical(name)))))
                .executes(context -> execute(context.getSource(), name, new String[0]));
        if (name.equals("moonbase")) {
            CommandTree.attachSubcommands(literal, CommandSyntax.subcommands(name), arguments,
                    child -> child.equals("help") ? null : wrap.apply(source -> source.getEntity() instanceof ServerPlayer player
                            && runtime != null && runtime.chat != null && runtime.chat.childAvailable(player, child)),
                    values(name), (context, args) -> execute(context.getSource(), name, args),
                    (child, branch) -> !child.equals("settings") ? null : wrap.apply(source ->
                            source.getEntity() instanceof ServerPlayer player && runtime != null && runtime.chat != null
                                    && runtime.chat.offersSetting(player, branch)));
        } else {
            CommandTree.attach(literal, name, arguments, null, values(name),
                    (context, args) -> execute(context.getSource(), name, args));
        }
        dispatcher.register(literal);
    }

    /** Suggests values for {@code alias}'s arguments, adding registry entries for item, enchantment, and world slots. */
    private static CommandTree.Values<CommandSourceStack> values(String alias) {
        return (source, typed, partial) -> source.getEntity() instanceof ServerPlayer player
                ? suggestions(player, alias, typed, partial) : List.of();
    }

    private static List<String> suggestions(ServerPlayer player, String alias, List<String> typed, String partial) {
        MinecraftUtilities game = runtime;
        if (game == null) {
            return List.of();
        }
        var slot = CommandSyntax.slot(alias, typed);
        if (slot == null) {
            return List.of();
        }
        var values = game.commands.suggestions(player, alias, typed, partial, slot);
        switch (slot.kind()) {
            case ITEM -> BuiltInRegistries.ITEM.keySet().stream().filter(id -> !id.getPath().equals("air"))
                    .map(Identifier::toString).sorted().forEach(values::add);
            case ENCHANTMENT -> game.server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).keySet().stream()
                    .map(Identifier::toString).sorted().forEach(values::add);
            case WORLD -> game.server.getAllLevels().forEach(level -> values.add(level.dimension().identifier().toString()));
            default -> {
                if (game.chat != null) values.addAll(game.chat.suggestions(player, alias, typed, slot));
            }
        }
        return values;
    }

    private static int execute(CommandSourceStack source, String name, String[] args) {
        if (runtime == null || !(source.getEntity() instanceof ServerPlayer player)) {
            return 0;
        }
        if (runtime.chat != null && ChatCommandNames.COMMANDS.contains(name)) {
            runtime.chat.execute(player, name, args, UtilityCommands.COMMANDS);
        } else {
            runtime.commands.execute(player, name, args);
        }
        return 1;
    }

    public static boolean standaloneChat(ServerPlayer player, String message) {
        MinecraftUtilities game = runtime;
        if (game == null || game.chat == null || !game.link.settings().utilitiesEnabled()) {
            return false;
        }
        game.server.execute(() -> {
            if (game.find(player.getUUID()) == player) {
                game.chat.intercept(player, message);
            }
        });
        return true;
    }

    /** Records the server's complete command tree once every mod has registered its commands. */
    public static void commandTree(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher) {
        CommandOwners.tree(dispatcher);
    }

    /** Refuses {@code command}, as a player typed it without the slash, when {@code command-restrictions} disables it. */
    public static boolean refuseCommand(ServerPlayer player, String command) {
        MinecraftUtilities game = runtime;
        if (game == null) {
            return false;
        }
        game.commands.commandInput(player, command);
        CommandRestrictions restrictions = game.link.settings().commands();
        if (!restrictions.active()) {
            return false;
        }
        String stripped = command.stripLeading();
        int end = stripped.indexOf(' ');
        String root = (end < 0 ? stripped : stripped.substring(0, end)).toLowerCase(java.util.Locale.ROOT);
        if (!restrictions.blocks(root, game.owners(restrictions, root), permission -> game.allowed(player, permission))) {
            return false;
        }
        // The two lines vanilla sends for a command it does not know, so a disabled command looks the same.
        String typed = command.strip();
        player.sendSystemMessage(Component.translatable("command.unknown.command").withStyle(ChatFormatting.RED));
        player.sendSystemMessage(Component.empty().withStyle(ChatFormatting.GRAY)
                .withStyle(style -> style.withClickEvent(new net.minecraft.network.chat.ClickEvent.SuggestCommand("/" + typed)))
                .append(Component.literal(typed).withStyle(ChatFormatting.RED, ChatFormatting.UNDERLINE))
                .append(Component.translatable("command.context.here").withStyle(ChatFormatting.RED, ChatFormatting.ITALIC)));
        return true;
    }

    /** Removes disabled and hidden commands from the command list sent to {@code player}. */
    public static void hideCommands(ServerPlayer player, com.mojang.brigadier.tree.RootCommandNode<?> root) {
        MinecraftUtilities game = runtime;
        if (game == null) {
            return;
        }
        CommandRestrictions restrictions = game.link.settings().commands();
        if (!restrictions.active()) {
            return;
        }
        root.getChildren().removeIf(node -> restrictions.hides(node.getName(), game.owners(restrictions, node.getName()),
                permission -> game.allowed(player, permission)));
    }

    private java.util.Set<String> owners(CommandRestrictions restrictions, String name) {
        return restrictions.needsOwners() && modsOf != null ? CommandOwners.of(name, modsOf) : java.util.Set.of();
    }

    public static String action(ServerPlayer player, BackendActions.Type type, String value) {
        MinecraftUtilities game = runtime;
        if (game == null || !game.link.settings().utilitiesEnabled()) {
            return null;
        }
        return switch (type) {
            case POWERTOOL_RUN -> game.runPowerTool(player, value) ? "" : null;
            case COMMAND -> !checkPermission(player, "moonbase.sudo.exempt", false) && game.command(player, value) ? "" : null;
            case VANISH -> {
                if (Boolean.parseBoolean(value)) game.commands.beforeVanish(player);
                MinecraftVanish.setVanished(player, Boolean.parseBoolean(value));
                yield "";
            }
            default -> game.commands.teleportAction(player, type, value);
        };
    }

    public static void dialogClick(ServerPlayer player, net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket packet) {
        MinecraftUtilities game = runtime;
        String id = packet.id().toString();
        if (game == null || !id.startsWith(dev.tkkr.moonbase.utility.DialogActions.PREFIX)) return;
        var tag = packet.payload().orElse(null);
        game.commands.dialogClick(player, id, (key, kind) -> {
            if (!(tag instanceof net.minecraft.nbt.CompoundTag fields)) return null;
            return kind.equals("number") ? fields.getFloat(key).map(Object::toString).orElse(null)
                    : fields.getString(key).orElse(null);
        }, game.chat, action -> game.sendAction.accept(player, SignedInput.dialogClick(player, action)));
    }

    @Override public dev.tkkr.moonbase.utility.SignEditor.Target signTarget(ServerPlayer player) {
        return MinecraftSigns.target(player, mayUseBlock);
    }

    @Override public void closeDialog(ServerPlayer player) {
        player.connection.send(net.minecraft.network.protocol.common.ClientboundClearDialogPacket.INSTANCE);
    }

    @Override public boolean dialog(ServerPlayer player, String json) {
        var dialog = net.minecraft.server.dialog.Dialog.DIRECT_CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE,
                com.google.gson.JsonParser.parseString(json)).getOrThrow();
        player.connection.send(new net.minecraft.network.protocol.common.ClientboundShowDialogPacket(
                net.minecraft.core.Holder.direct(dialog)));
        return true;
    }

    @Override public UUID id(ServerPlayer player) { return player.getUUID(); }
    @Override public String name(ServerPlayer player) { return player.getGameProfile().name(); }
    @Override
    public void afkChanged(ServerPlayer player, boolean away) {
        MinecraftVanish.afkChanged(player, away);
    }

    public static void movementInput(ServerPlayer player) {
        if (runtime != null) runtime.commands.movementInput(player, runtime.movement(player));
    }

    @Override
    public Movement movement(ServerPlayer player) {
        var input = player.getLastClientInput();
        return Movement.of(input.forward(), input.backward(), input.left(), input.right(),
                input.jump(), input.shift(), player.getAbilities().flying || player.isInWater() || player.isInLava());
    }

    @Override
    public long idleMillis(ServerPlayer player) {
        return net.minecraft.util.Util.getMillis() - player.getLastActionTime();
    }

    @Override
    public PlayerStats stats(ServerPlayer player) {
        var stats = player.getStats();
        long centimetres = (long) stats.getValue(Stats.CUSTOM, Stats.WALK_ONE_CM)
                + stats.getValue(Stats.CUSTOM, Stats.SPRINT_ONE_CM) + stats.getValue(Stats.CUSTOM, Stats.CROUCH_ONE_CM);
        return new PlayerStats(stats.getValue(Stats.CUSTOM, Stats.DEATHS), stats.getValue(Stats.CUSTOM, Stats.PLAYER_KILLS),
                stats.getValue(Stats.CUSTOM, Stats.MOB_KILLS), centimetres / 100, stats.getValue(Stats.CUSTOM, Stats.JUMP));
    }

    @Override public int ping(ServerPlayer player) { return player.connection.latency(); }
    @Override public int seaLevel(ServerPlayer player) { return player.level().getSeaLevel(); }
    @Override public int experienceLevel(ServerPlayer player) { return player.experienceLevel; }
    @Override public String biome(ServerPlayer player) {
        return player.level().getBiome(player.blockPosition()).unwrapKey()
                .map(key -> key.identifier().getPath()).orElse("");
    }

    @Override public long time(ServerPlayer player) { return player.level().getDefaultClockTime(); }
    @Override public ServerPlayer find(String name) { return server.getPlayerList().getPlayerByName(name); }
    @Override public ServerPlayer find(UUID id) { return server.getPlayerList().getPlayer(id); }
    @Override public java.util.List<ServerPlayer> players() { return server.getPlayerList().getPlayers(); }

    @Override
    public boolean allowed(ServerPlayer player, String permission) {
        if (UtilityCommands.VANISH_SEE.equals(permission) || UtilityCommands.VANISH_JOIN.equals(permission)
                || Gameplay.COMBAT_BYPASS.equals(permission)) {
            return checkPermission(player, permission, false);
        }
        return checkPermission(player, permission,
                UtilityDefaults.isPublic(permission) || StandaloneChat.publiclyAvailable(permission)
                || (!permission.equals("moonbase.socialspy.default") && server.getPlayerList().isOp(new NameAndId(player.getGameProfile()))));
    }

    public static boolean checkPermission(ServerPlayer player, String permission, boolean fallback) {
        try {
            return LuckPermsAccess.check(player, permission, fallback);
        } catch (IllegalStateException | LinkageError unavailable) {
            return fallback;
        }
    }

    private static final class LuckPermsAccess {
        static boolean check(ServerPlayer player, String permission, boolean fallback) {
            var adapter = LuckPermsProvider.get().getPlayerAdapter(ServerPlayer.class);
            Tristate result = adapter.getPermissionData(player).checkPermission(permission);
            return result == Tristate.UNDEFINED ? fallback : result.asBoolean();
        }
    }

    @Override
    public Position position(ServerPlayer player) {
        return new Position(player.level().dimension().identifier().toString(), player.getX(), player.getY(), player.getZ(),
                player.getYRot(), player.getXRot());
    }

    @Override
    public boolean teleport(ServerPlayer player, Position position) {
        Identifier identifier = Identifier.tryParse(position.world());
        var world = identifier == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, identifier));
        return world != null && player.teleportTo(world, position.x(), position.y(), position.z(), Set.of(),
                position.yaw(), position.pitch(), true);
    }

    @Override
    public Position spawn(ServerPlayer player) {
        var respawn = server.getRespawnData();
        BlockPos pos = respawn.pos();
        return new Position(respawn.dimension().identifier().toString(), pos.getX() + 0.5, pos.getY(),
                pos.getZ() + 0.5, respawn.yaw(), respawn.pitch());
    }

    @Override
    public Position world(ServerPlayer player, String name, boolean findSafeLanding) {
        var from = player.level();
        Identifier key = name.isEmpty()
                ? (from.dimension() == Level.NETHER ? Level.OVERWORLD : Level.NETHER).identifier()
                : Identifier.tryParse(UtilityArguments.standardWorldId(name));
        var to = key == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, key));
        if (to == null) {
            return null;
        }
        Position here = position(player);
        double factor = from.dimensionType().coordinateScale() / to.dimensionType().coordinateScale();
        Position scaled = new Position(key.toString(), here.x() * factor, here.y(), here.z() * factor, here.yaw(), here.pitch());
        if (!findSafeLanding) {
            return scaled;
        }
        BlockPos column = BlockPos.containing(scaled.x(), scaled.y(), scaled.z());
        if (!to.getWorldBorder().isWithinBounds(column)) {
            return null;
        }
        return UtilityArguments.nearestLanding(column.getY(), to.getMinY() + 1, to.getMaxY() - 1,
                y -> safeAbove(player, to, new BlockPos(column.getX(), y, column.getZ())));
    }

    @Override
    public Position bed(ServerPlayer player) {
        if (player.getRespawnConfig() == null) {
            return null;
        }
        var target = player.findRespawnPositionAndUseSpawnBlock(true,
                net.minecraft.world.level.portal.TeleportTransition.DO_NOTHING);
        if (target.missingRespawnBlock()) {
            return null;
        }
        var pos = target.position();
        return new Position(target.newLevel().dimension().identifier().toString(), pos.x, pos.y, pos.z,
                target.yRot(), target.xRot());
    }

    @Override
    public Position top(ServerPlayer player) {
        BlockPos surface = player.level().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                player.blockPosition());
        return safeAbove(player, player.level(), surface);
    }

    @Override
    public Position bottom(ServerPlayer player) {
        BlockPos here = player.blockPosition();
        var level = player.level();
        int top = Math.min(here.getY(), level.getMaxY() - 1);
        for (int y = level.getMinY() + 1; y <= top; y++) {
            Position destination = safeAbove(player, level, new BlockPos(here.getX(), y, here.getZ()));
            if (destination != null) {
                return destination;
            }
        }
        return null;
    }

    @Override
    public Position jump(ServerPlayer player) {
        var eye = player.getEyePosition();
        var hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(128)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK ? safeAbove(player, player.level(), hit.getBlockPos().above()) : null;
    }

    private Position safeAbove(ServerPlayer player, net.minecraft.server.level.ServerLevel level, BlockPos feet) {
        if (feet.getY() <= level.getMinY() || feet.getY() >= level.getMaxY()
                || !level.getWorldBorder().isWithinBounds(feet)) {
            return null;
        }
        BlockPos head = feet.above();
        var ground = level.getBlockState(feet.below());
        var feetState = level.getBlockState(feet);
        var headState = level.getBlockState(head);
        if (!ground.isSolid() || unsafe(ground) || unsafe(feetState) || unsafe(headState)
                || !feetState.getFluidState().isEmpty() || !headState.getFluidState().isEmpty()
                || !feetState.getCollisionShape(level, feet).isEmpty() || !headState.getCollisionShape(level, head).isEmpty()) {
            return null;
        }
        return new Position(level.dimension().identifier().toString(), feet.getX() + 0.5, feet.getY(),
                feet.getZ() + 0.5, player.getYRot(), player.getXRot());
    }

    static boolean unsafe(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.CACTUS) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_PORTAL) || state.is(Blocks.END_GATEWAY);
    }

    /** Half the width and the height of a standing player's hitbox. */
    private static final double HALF_WIDTH = 0.3;
    private static final double HEIGHT = 1.8;
    /** The farthest a player can fall without taking damage. */
    private static final int SAFE_FALL = 3;

    private net.minecraft.server.level.ServerLevel level(Position position) {
        Identifier identifier = Identifier.tryParse(position.world());
        return identifier == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, identifier));
    }

    @Override
    public boolean safe(ServerPlayer player, Position destination, boolean supported) {
        var level = level(destination);
        if (level == null) {
            return true;
        }
        double x = destination.x();
        double y = destination.y();
        double z = destination.z();
        // Collision checks treat chunks that are not loaded as empty, so load the ones the player would stand in.
        for (int chunkX = (int) Math.floor(x - HALF_WIDTH) >> 4; chunkX <= (int) Math.floor(x + HALF_WIDTH) >> 4; chunkX++) {
            for (int chunkZ = (int) Math.floor(z - HALF_WIDTH) >> 4; chunkZ <= (int) Math.floor(z + HALF_WIDTH) >> 4; chunkZ++) {
                level.getChunk(chunkX, chunkZ);
            }
        }
        var body = new net.minecraft.world.phys.AABB(x - HALF_WIDTH, y, z - HALF_WIDTH, x + HALF_WIDTH, y + HEIGHT,
                z + HALF_WIDTH);
        if (y < level.getMinY() || !level.getWorldBorder().isWithinBounds(BlockPos.containing(x, y, z))
                || !level.noCollision(body)
                || blocks(level, x, y - 0.5, z, y + HEIGHT, state -> unsafe(state) || state.is(Blocks.LAVA_CAULDRON)
                        || state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA))) {
            return false;
        }
        return !supported || !level.noCollision(new net.minecraft.world.phys.AABB(x - HALF_WIDTH, y - SAFE_FALL,
                z - HALF_WIDTH, x + HALF_WIDTH, y, z + HALF_WIDTH))
                || blocks(level, x, y - SAFE_FALL, z, y,
                        state -> state.getFluidState().is(net.minecraft.tags.FluidTags.WATER));
    }

    /** Reports whether any block a standing player's footprint covers between {@code bottom} and {@code top} matches. */
    private static boolean blocks(net.minecraft.server.level.ServerLevel level, double x, double bottom, double z,
                                  double top,
                                  java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> test) {
        var cursor = new BlockPos.MutableBlockPos();
        for (int blockX = (int) Math.floor(x - HALF_WIDTH); blockX <= (int) Math.floor(x + HALF_WIDTH); blockX++) {
            for (int blockZ = (int) Math.floor(z - HALF_WIDTH); blockZ <= (int) Math.floor(z + HALF_WIDTH); blockZ++) {
                for (int blockY = Math.max(level.getMinY(), (int) Math.floor(bottom));
                        blockY <= Math.min(level.getMaxY(), (int) Math.floor(top)); blockY++) {
                    if (test.test(level.getBlockState(cursor.set(blockX, blockY, blockZ)))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public Position nearestSafe(ServerPlayer player, Position destination, int radius) {
        var level = level(destination);
        if (level == null) {
            return null;
        }
        BlockPos center = BlockPos.containing(destination.x(), destination.y(), destination.z());
        return UtilityArguments.nearestSafe(center.getX(), center.getY(), center.getZ(), radius,
                UtilityCommands.LANDING_HEIGHT, level.getMinY() + 1, level.getMaxY() - 1, (x, y, z) -> {
                    Position spot = safeAbove(player, level, new BlockPos(x, y, z));
                    return spot == null ? null : new Position(spot.world(), spot.x(), spot.y(), spot.z(),
                            destination.yaw(), destination.pitch());
                });
    }

    private Item item(ServerPlayer player, String input) {
        if (input.isEmpty()) {
            return player.getMainHandItem().getItem();
        }
        Identifier id = Identifier.tryParse(input);
        return id == null ? Items.AIR : BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
    }

    @Override
    public String itemId(ServerPlayer player, String input) {
        Item item = item(player, input);
        return item == Items.AIR ? null : BuiltInRegistries.ITEM.getKey(item).toString();
    }

    @Override
    public boolean operation(ServerPlayer player, String command, String[] args) {
        switch (command) {
            case "item" -> {
                Item item = args.length == 0 ? Items.AIR : item(player, args[0]);
                int amount = UtilityArguments.itemCount(args);
                if (item == Items.AIR || amount == 0 || !item.isEnabled(player.level().enabledFeatures())) {
                    return false;
                }
                while (amount > 0) {
                    int next = Math.min(amount, item.getDefaultMaxStackSize());
                    ItemStack stack = new ItemStack(item, next);
                    addOrDrop(player, stack);
                    amount -= next;
                }
            }
            case "more" -> {
                ItemStack held = player.getMainHandItem();
                if (held.isEmpty()) {
                    return false;
                }
                held.setCount(held.getOrDefault(DataComponents.MAX_STACK_SIZE, 1));
            }
            case "hat" -> {
                ItemStack held = player.getMainHandItem();
                if (held.isEmpty()) {
                    return false;
                }
                ItemStack previous = player.getItemBySlot(EquipmentSlot.HEAD);
                player.setItemSlot(EquipmentSlot.HEAD, held.split(1));
                addOrDrop(player, previous);
            }
            case "itemname" -> {
                ItemStack held = player.getMainHandItem();
                if (held.isEmpty()) {
                    return false;
                }
                if (args.length == 0) {
                    held.remove(DataComponents.CUSTOM_NAME);
                } else {
                    held.set(DataComponents.CUSTOM_NAME, Component.literal(String.join(" ", args)));
                }
            }
            case "itemlore" -> {
                ItemStack held = player.getMainHandItem();
                if (held.isEmpty()) {
                    return false;
                }
                var existing = held.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines();
                var lore = UtilityArguments.lore(existing, args, Component::literal);
                if (lore == null) {
                    return false;
                }
                held.set(DataComponents.LORE, new ItemLore(lore));
            }
            case "enchant" -> {
                var id = args.length == 0 ? null : Identifier.tryParse(args[0]);
                var registry = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                var enchantment = id == null ? null : registry.get(id).orElse(null);
                ItemStack held = player.getMainHandItem();
                if (enchantment == null || args.length > 2 || held.isEmpty()) {
                    return false;
                }
                int level = args.length == 1 ? 1 : UtilityArguments.boundedInt(args[1], 0, enchantment.value().getMaxLevel());
                if (level == 0) {
                    EnchantmentHelper.updateEnchantments(held, set -> set.set(enchantment, 0));
                } else if (level < 0 || !enchantment.value().canEnchant(held)
                        || held.getEnchantments().keySet().stream().anyMatch(old ->
                        !old.equals(enchantment) && !Enchantment.areCompatible(old, enchantment))) {
                    return false;
                } else {
                    held.enchant(enchantment, level);
                }
            }
            case "clearinventory" -> {
                if (args.length != 0) {
                    return false;
                }
                player.getInventory().clearContent();
            }
            case "exp" -> {
                int amount = UtilityArguments.boundedInt(args[1], 0, 10000);
                if (amount < 0) {
                    return false;
                }
                if (args[0].equals("give")) {
                    player.giveExperienceLevels(amount);
                } else {
                    player.setExperienceLevels(amount);
                    player.setExperiencePoints(0);
                }
            }
            case "rest" -> player.resetStat(Stats.CUSTOM.get(Stats.TIME_SINCE_REST));
            case "gamemode" -> {
                GameType mode = GameType.byName(UtilityArguments.mode(args), null);
                if (mode == null) {
                    return false;
                }
                player.setGameMode(mode);
            }
            case "time", "day", "night" -> {
                long time = UtilityArguments.time(command, args);
                var level = player.level();
                var clock = level.dimensionType().defaultClock().orElse(null);
                if (time < 0 || clock == null) {
                    return false;
                }
                long current = level.getDefaultClockTime();
                long next = current - Math.floorMod(current, 24000) + time % 24000;
                level.clockManager().setTotalTicks(clock, next < current ? next + 24000 : next);
            }
            case "weather" -> {
                var weather = UtilityArguments.Weather.parse(args);
                if (weather == null) {
                    return false;
                }
                var data = player.level().getWeatherData();
                data.setRaining(weather.rain());
                data.setThundering(weather.thunder());
                data.setClearWeatherTime(weather.rain() ? 0 : weather.ticks());
                data.setRainTime(weather.rain() ? weather.ticks() : 0);
                data.setThunderTime(weather.thunder() ? weather.ticks() : 0);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void addOrDrop(ServerPlayer player, ItemStack stack) {
        if (!stack.isEmpty()) {
            player.getInventory().add(stack);
            if (!stack.isEmpty()) {
                PlayerState.drop(player, stack);
            }
        }
    }

    private static boolean strike(net.minecraft.server.level.ServerLevel level, net.minecraft.world.phys.Vec3 at, boolean visualOnly) {
        // Looked up by ID because 26.2 moved the LIGHTNING_BOLT constant from EntityType to EntityTypes.
        var bolt = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("lightning_bolt"))
                .create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        if (!(bolt instanceof LightningBolt lightning)) {
            return false;
        }
        lightning.setVisualOnly(visualOnly);
        bolt.snapTo(at);
        return level.addFreshEntity(bolt);
    }

    @Override
    public boolean gameplay(ServerPlayer player, String command, float value) {
        switch (command) {
            case "fly" -> {
                var abilities = player.getAbilities();
                abilities.mayfly = !abilities.mayfly;
                abilities.flying &= abilities.mayfly;
                player.onUpdateAbilities();
            }
            case "flyspeed" -> {
                player.getAbilities().setFlyingSpeed(value / 2);
                player.onUpdateAbilities();
            }
            case "walkspeed" -> {
                player.getAbilities().setWalkingSpeed(value / 2);
                player.onUpdateAbilities();
            }
            case "heal" -> {
                player.setHealth(player.getMaxHealth());
                player.clearFire();
            }
            case "feed" -> {
                player.getFoodData().setFoodLevel(20);
                player.getFoodData().setSaturation(20);
            }
            case "repair" -> {
                ItemStack item = player.getMainHandItem();
                if (!item.isDamaged()) {
                    return false;
                }
                item.setDamageValue(0);
            }
            case "extinguish" -> player.clearFire();
            case "lightning" -> {
                if (!strike(player.level(), player.position(), true)) {
                    return false;
                }
                player.hurtServer(player.level(), player.damageSources().lightningBolt(), UtilityCommands.LIGHTNING_DAMAGE);
            }
            case "kittycannon" -> {
                return CannonKitten.launch(player);
            }
            case "lightning-sight" -> {
                var eye = player.getEyePosition();
                var hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(128)),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
                return hit.getType() == HitResult.Type.BLOCK && strike(player.level(), hit.getLocation(), false);
            }
            case "hover" -> {
                var abilities = player.getAbilities();
                if (!abilities.mayfly) {
                    return false;
                }
                abilities.flying = true;
                player.onUpdateAbilities();
            }
            case "suicide" -> {
                player.kill(player.level());
                return player.isDeadOrDying();
            }
            case "invuln" -> PlayerState.setInvulnerable(player, !PlayerState.invulnerable(player));
            case "enderchest" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> ChestMenu.threeRows(id, inventory, player.getEnderChestInventory()),
                    Component.translatable("container.enderchest")));
            case "workbench" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> new CraftingMenu(id, inventory,
                            ContainerLevelAccess.create(player.level(), player.blockPosition())) {
                        @Override public boolean stillValid(Player player) { return true; }
                    }, Component.translatable("container.crafting")));
            case "anvil" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> new AnvilMenu(id, inventory,
                            ContainerLevelAccess.create(player.level(), player.blockPosition())) {
                        @Override public boolean stillValid(Player player) { return true; }
                    }, Component.translatable("container.repair")));
            case "grindstone" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> new GrindstoneMenu(id, inventory,
                            ContainerLevelAccess.create(player.level(), player.blockPosition())) {
                        @Override public boolean stillValid(Player player) { return true; }
                    }, Component.translatable("container.grindstone_title")));
            case "stonecutter" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> new StonecutterMenu(id, inventory,
                            ContainerLevelAccess.create(player.level(), player.blockPosition())) {
                        @Override public boolean stillValid(Player player) { return true; }
                    }, Component.translatable("container.stonecutter")));
            case "cartographytable" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> new CartographyTableMenu(id, inventory,
                            ContainerLevelAccess.create(player.level(), player.blockPosition())) {
                        @Override public boolean stillValid(Player player) { return true; }
                    }, Component.translatable("container.cartography_table")));
            case "loom" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> new LoomMenu(id, inventory,
                            ContainerLevelAccess.create(player.level(), player.blockPosition())) {
                        @Override public boolean stillValid(Player player) { return true; }
                    }, Component.translatable("container.loom")));
            case "smithingtable" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> new SmithingMenu(id, inventory,
                            ContainerLevelAccess.create(player.level(), player.blockPosition())) {
                        @Override public boolean stillValid(Player player) { return true; }
                    }, Component.translatable("container.upgrade")));
            case "wastebin" -> player.openMenu(new SimpleMenuProvider(
                    (id, inventory, viewer) -> ChestMenu.sixRows(id, inventory, new SimpleContainer(54)),
                    Component.literal("Wastebin")));
            default -> { return false; }
        }
        return true;
    }

    @Override
    public void environment(ServerPlayer player, Gameplay previous, Gameplay next) {
        PlayerEnvironment.apply(player, previous, next);
    }

    @Override
    public void actionBar(ServerPlayer player, String text) {
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket(Component.literal(text)));
    }

    private static final List<EquipmentSlot> GEAR = List.of(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

    @Override
    public List<Gameplay.Gear> gear(ServerPlayer player) {
        var result = new java.util.ArrayList<Gameplay.Gear>();
        for (var slot : GEAR) {
            ItemStack stack = player.getItemBySlot(slot);
            if (!stack.isDamageableItem() || stack.getDamageValue() == 0) continue;
            int max = stack.getMaxDamage();
            result.add(new Gameplay.Gear(slot.name(), BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                    stack.getHoverName().getString(), Math.max(0, max - stack.getDamageValue()), max));
        }
        return result;
    }

    @Override
    public void fullbright(ServerPlayer player, boolean enabled) {
        MobEffectInstance effect = enabled
                ? new MobEffectInstance(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, 0, false, false, false)
                : player.getEffect(MobEffects.NIGHT_VISION);
        if (effect == null) {
            player.connection.send(new ClientboundRemoveMobEffectPacket(player.getId(), MobEffects.NIGHT_VISION));
        } else {
            player.connection.send(new ClientboundUpdateMobEffectPacket(player.getId(), effect, true));
        }
    }

    @Override
    public boolean ability(ServerPlayer player, String ability) {
        return ability.equals("fly") ? player.getAbilities().mayfly : PlayerState.invulnerable(player);
    }

    @Override
    public String current(ServerPlayer player, String setting) {
        ItemStack held = player.getMainHandItem();
        return switch (setting) {
            case "gamemode" -> player.gameMode.getGameModeForPlayer().getName();
            case "itemname" -> {
                Component name = held.get(DataComponents.CUSTOM_NAME);
                yield name == null ? null : name.getString();
            }
            case "enchanted" -> Boolean.toString(!held.getEnchantments().isEmpty());
            default -> null;
        };
    }

    @Override
    public boolean command(ServerPlayer player, String command) {
        runAsTyped(player, command);
        return true;
    }

    /** Runs {@code command} as {@code player}, parsed the way the server parses a command the player typed. */
    static void runAsTyped(ServerPlayer player, String command) {
        PlayerCommands.run(player, command, sourceContexts);
    }

    @Override
    public String eligibleUnlimitedItem(ServerPlayer player, String name) {
        var identifier = Identifier.tryParse(name);
        var item = name.isEmpty() ? player.getMainHandItem().getItem()
                : identifier == null ? null : BuiltInRegistries.ITEM.getValue(identifier);
        return item instanceof BlockItem ? BuiltInRegistries.ITEM.getKey(item).toString() : null;
    }

    @Override
    public void unsafeLanding(ServerPlayer player, String code) {
        sendAction.accept(player, SignedInput.unsafeLanding(player, code));
    }

    public static boolean usePowerTool(ServerPlayer player) {
        MinecraftUtilities game = runtime;
        return game != null && !player.isSpectator() && player.isAlive() && game.commands.usePowerTool(player,
                command -> game.runPowerTool(player, command),
                item -> game.sendAction.accept(player, SignedInput.powerTool(player, item)));
    }

    private boolean runPowerTool(ServerPlayer player, String command) {
        // Vanilla strips one slash. Preserve roots such as /wand from a binding of //wand.
        return !refuseCommand(player, command) && command(player, "/" + command);
    }

    private final Map<String, ServerBossEvent> alertBars = new java.util.HashMap<>();

    @Override public void alert(String id, Alert.Frame frame) {
        if (frame == null) {
            var removed = alertBars.remove(id);
            if (removed != null) removed.removeAllPlayers();
            return;
        }
        var colour = BossEvent.BossBarColor.valueOf(frame.colour().toUpperCase(java.util.Locale.ROOT));
        var bar = alertBars.computeIfAbsent(id, ignored -> new ServerBossEvent(UUID.randomUUID(),
                Component.literal(frame.title()), colour, BossEvent.BossBarOverlay.PROGRESS));
        bar.setName(Component.literal(frame.title()));
        bar.setColor(colour);
        bar.setProgress(frame.progress());
        // A respawn replaces the ServerPlayer instance without a disconnect.
        for (ServerPlayer viewer : java.util.List.copyOf(bar.getPlayers())) {
            if (find(viewer.getUUID()) != viewer) bar.removePlayer(viewer);
        }
        for (ServerPlayer player : players()) bar.addPlayer(player);
    }

    @Override public boolean sit(ServerPlayer player) {
        return Seat.sit(player, null, link.settings().utilities());
    }

    public static boolean sit(ServerPlayer player, BlockPos block) {
        return runtime != null && runtime.commands.gameplayEnabled(player, "sitting")
                && Seat.sit(player, block, runtime.link.settings().utilities());
    }

    public static ItemStack refillCandidate(ServerPlayer player, ItemStack stack) {
        return runtime != null && stack.getCount() == 1 && stack.isStackable() && !player.isCreative()
                && stack == player.getMainHandItem() && runtime.commands.gameplayEnabled(player, "refill")
                ? stack.copy() : ItemStack.EMPTY;
    }

    public static void refill(ServerPlayer player, ItemStack match) {
        if (match.isEmpty() || !player.isAlive() || !player.getMainHandItem().isEmpty()) return;
        var inventory = player.getInventory();
        for (int i = 9; i < 36; i++) {
            var stack = inventory.getItem(i);
            if (ItemStack.isSameItemSameComponents(stack, match)) {
                inventory.setItem(i, ItemStack.EMPTY);
                inventory.setItem(inventory.getSelectedSlot(), stack);
                inventory.setChanged();
                player.inventoryMenu.broadcastChanges();
                return;
            }
        }
    }

    public static boolean isUnlimited(ServerPlayer player, ItemStack stack) {
        MinecraftUtilities game = runtime;
        return game != null && stack.getItem() instanceof BlockItem && stack.getComponentsPatch().isEmpty()
                && game.commands.isUnlimited(player, BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
    }

    @Override
    public void inventory(ServerPlayer viewer, ServerPlayer target) {
        SimpleContainer contents = new SimpleContainer(54);
        var source = target.getInventory();
        for (int slot = 0; slot < source.getContainerSize() && slot < contents.getContainerSize(); slot++) {
            contents.setItem(slot, source.getItem(slot).copy());
        }
        viewer.openMenu(new SimpleMenuProvider((id, inventory, player) ->
                new ChestMenu(MenuType.GENERIC_9x6, id, inventory, contents, 6) {
                    @Override public void clicked(int slot, int button, ContainerInput type, Player viewer) {
                    }
                    @Override public ItemStack quickMoveStack(Player viewer, int slot) { return ItemStack.EMPTY; }
                }, Component.literal(name(target) + " — inventory")));
    }

    @Override
    public boolean vanish(ServerPlayer player) {
        boolean hidden = MinecraftVanish.toggle(player);
        if (chat != null) chat.visibilityChanged(player, hidden);
        return hidden;
    }

    @Override
    public boolean concealed(ServerPlayer player) {
        return MinecraftVanish.concealed(player.getUUID());
    }

    @Override
    public boolean vanished(ServerPlayer player) {
        return MinecraftVanish.hidden(player);
    }

    @Override
    public boolean canSee(ServerPlayer viewer, ServerPlayer target) {
        return MinecraftVanish.canSee(viewer, target);
    }

    @Override
    public void schedule(long millis, Runnable task) {
        java.util.concurrent.CompletableFuture.delayedExecutor(millis, java.util.concurrent.TimeUnit.MILLISECONDS)
                .execute(() -> {
                    if (runtime == this) {
                        server.execute(task);
                    }
                });
    }

    @Override
    public void message(ServerPlayer player, String prefix, String template, Map<String, String> values) {
        player.sendSystemMessage(Component.empty().append(UtilityMessageRenderer.render(prefix, Map.of()))
                .append(UtilityMessageRenderer.render(template, values)));
    }

    @Override
    public void close() {
        unregisterTab.run();
        checkpoints.shutdown();
        for (ServerPlayer player : players()) {
            if (player.getVehicle() instanceof Seat seat) seat.discard();
        }
        players().forEach(commands::disconnected);
        if (chat != null) {
            chat.close();
        }
        commands.close();
        link.close();
    }
}

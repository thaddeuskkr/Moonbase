package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.utility.AdventureAlert;
import dev.tkkr.moonbase.utility.Alert;
import dev.tkkr.moonbase.utility.DialogSettings;
import dev.tkkr.moonbase.utility.Gameplay;
import dev.tkkr.moonbase.utility.ClickArguments;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.utility.PlayerStats;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.CommandTree;
import dev.tkkr.moonbase.utility.StandaloneChat;
import dev.tkkr.moonbase.utility.ChatCommandNames;
import dev.tkkr.moonbase.utility.UtilityCommands.Movement;
import dev.tkkr.moonbase.utility.UtilityCommands.Position;
import dev.tkkr.moonbase.utility.UtilityDefaults;
import dev.tkkr.moonbase.utility.UtilityArguments;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.GameMode;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Statistic;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.attribute.Attribute;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.IOException;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class PaperUtilities implements UtilityCommands.Platform<Player>, Listener {
    private static final String VANISH_SEE = UtilityCommands.VANISH_SEE;
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private final MoonbasePaperPlugin plugin;
    private final UtilityCommands<Player> commands;
    private final BackendLink link;
    private final StandaloneChat<Player> chat;
    /** Concurrent because the server-list ping reads it off the main thread. */
    private final PaperSeats seats;
    private final Set<UUID> vanished = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final PaperVanishCoverage coverage;
    private final Set<Cat> kittens = new java.util.HashSet<>();
    /**
     * Players on a linked server who arrived before the proxy said whether they are vanished. Other players cannot
     * see them until it does, so a vanished player never shows up for a moment.
     */
    private final Set<UUID> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private Runnable unregisterTab = () -> { };

    PaperUtilities(MoonbasePaperPlugin plugin, BackendLink link) throws IOException {
        this.plugin = plugin;
        this.link = link;
        coverage = new PaperVanishCoverage(vanished, pending);
        commands = new UtilityCommands<>(this, link::settings, plugin.getDataPath(), link.networked(), Clock.systemUTC(),
                plugin.getLogger()::warning);
        seats = new PaperSeats(commands::combatBlocked);
        chat = link.networked() ? null : new StandaloneChat<>(this, link, plugin.getDataPath(), Clock.systemUTC(),
                plugin.getLogger()::warning, commands::known, commands);
        if (chat != null) {
            if (plugin.getServer().getPluginManager().isPluginEnabled("TAB")) {
                unregisterTab = dev.tkkr.moonbase.utility.TabAfk.register(commands::away, plugin.getLogger()::warning);
            }
            chat.passwordPrompt(new GroupPasswordDialog(plugin));
            plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, () -> {
                commands.checkpointActivity();
                chat.checkpoint();
            }, 600, 600);
            var announcer = new dev.tkkr.moonbase.utility.StandaloneAnnouncer<>(this,
                    () -> link.settings().announcements(), Clock.systemUTC());
            plugin.getServer().getScheduler().runTaskTimer(plugin, announcer::tick, 20, 20);
            plugin.getServer().getScheduler().runTaskTimer(plugin, chat::tickAlert, 10, 10);
        }
        plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> commands.samplePlayers(plugin::relayPresence), 20, 60);
        plugin.getServer().getScheduler().runTaskTimer(plugin, commands::gameplayTick, 10, 10);
        plugin.getServer().getScheduler().runTaskTimer(plugin, seats::tick, 1, 1);
        for (String node : DialogSettings.PERMISSIONS) registerPermission(node, PermissionDefault.TRUE);
        for (String key : Gameplay.PERMISSIONS) registerPermission(Gameplay.permission(key), PermissionDefault.TRUE);
        var commandNames = UtilityCommands.backendCommands(link.networked());
        for (String alias : commandNames) {
            String permission = permission(alias);
            registerPermission(permission, UtilityDefaults.isPublic(permission) || StandaloneChat.publiclyAvailable(permission)
                    ? PermissionDefault.TRUE : PermissionDefault.OP);
        }
        if (chat != null) {
            for (String channel : new String[]{"local", "global", "group"}) {
                registerPermission("moonbase.channel." + channel + ".send", PermissionDefault.TRUE);
                registerPermission("moonbase.channel." + channel + ".receive", PermissionDefault.TRUE);
            }
        }
        for (String permission : new String[]{VANISH_SEE, UtilityCommands.VANISH_JOIN, Gameplay.COMBAT_BYPASS, "moonbase.sudo.exempt", "moonbase.socialspy.default"}) {
            registerPermission(permission, PermissionDefault.FALSE);
        }
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            for (String alias : commandNames) {
                if (VANILLA_NAMES.contains(alias)) {
                    event.registrar().register(vanillaOverride(alias));
                    continue;
                }
                event.registrar().register(command(alias));
            }
            if (!link.networked()) {
                // Velocity runs a linked network's aliases. Paper re-registers these on /minecraft:reload.
                for (var alias : link.settings().aliases().all()) {
                    event.registrar().register(alias(alias));
                }
            }
        });
        // Apply vanish sanitization before deciding which viewers receive a death announcement.
        plugin.getServer().getPluginManager().registerEvents(coverage, plugin);
        plugin.getServer().getPluginManager().registerEvents(new PaperSigns(commands.signs), plugin);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /**
     * Reads every slot but the last with the player profile argument, which the client accepts for any word without
     * spaces, so {@code *}, {@code @s}, namespaced IDs, and relative coordinates all parse.
     */
    private static final CommandTree.Arguments<CommandSourceStack> ARGUMENTS = new CommandTree.Arguments<>() {
        @Override
        public com.mojang.brigadier.arguments.ArgumentType<?> word(CommandSyntax.Slot slot) {
            return io.papermc.paper.command.brigadier.argument.ArgumentTypes.playerProfiles();
        }

        @Override
        public com.mojang.brigadier.arguments.ArgumentType<?> greedy() {
            return com.mojang.brigadier.arguments.StringArgumentType.greedyString();
        }

        @Override
        public com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> suggestions(
                java.util.function.BiFunction<CommandSourceStack, com.mojang.brigadier.suggestion.SuggestionsBuilder,
                        java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>> provider) {
            return (context, builder) -> provider.apply(context.getSource(), builder);
        }
    };

    /** Moonbase's command {@code alias}, with its named arguments and suggestions. */
    private com.mojang.brigadier.tree.LiteralCommandNode<CommandSourceStack> command(String alias) {
        var literal = io.papermc.paper.command.brigadier.Commands.literal(alias)
                .requires(source -> source.getSender() instanceof Player player && link.settings().available(alias)
                        && (chat != null && ChatCommandNames.COMMANDS.contains(alias)
                        ? chat.canRun(player, alias) : allowed(player, PaperUtilities.permission(alias))))
                .executes(context -> run(context.getSource(), alias, new String[0]));
        if (alias.equals("moonbase")) {
            CommandTree.attachSubcommands(literal, CommandSyntax.subcommands(alias), ARGUMENTS,
                    name -> name.equals("help") ? null : source -> source.getSender() instanceof Player player
                            && chat != null && chat.childAvailable(player, name),
                    values(alias), (context, args) -> run(context.getSource(), alias, args),
                    (name, branch) -> !name.equals("settings") ? null : source -> source.getSender() instanceof Player player
                            && chat != null && chat.offersSetting(player, branch));
        } else {
            CommandTree.attach(literal, alias, ARGUMENTS, null, values(alias),
                    (context, args) -> run(context.getSource(), alias, args));
        }
        return literal.build();
    }

    /**
     * A standalone {@code command-aliases} entry. The player runs its expanded command as if they typed it, so other
     * plugins and {@code command-restrictions} see it.
     */
    private com.mojang.brigadier.tree.LiteralCommandNode<CommandSourceStack> alias(
            dev.tkkr.moonbase.utility.CommandAliases.Alias alias) {
        String name = alias.name();
        com.mojang.brigadier.Command<CommandSourceStack> executor = context -> {
            if (context.getSource().getSender() instanceof Player player) {
                dev.tkkr.moonbase.utility.CommandAliases.run(this, link.settings(), player, name,
                        CommandTree.rest(context), command -> player.chat("/" + command));
            }
            return com.mojang.brigadier.Command.SINGLE_SUCCESS;
        };
        var literal = io.papermc.paper.command.brigadier.Commands.literal(name)
                .requires(source -> source.getSender() instanceof Player player
                        && link.settings().aliases().get(name).map(current -> current.permission() == null
                        || allowed(player, current.permission())).orElse(false))
                .executes(executor);
        dev.tkkr.moonbase.utility.CommandAliases.attach(literal, alias, ARGUMENTS, executor,
                (source, prefix) -> source.getSender() instanceof Player player
                        ? players().stream().filter(other -> canSee(player, other)).map(this::name).toList()
                        : java.util.List.of());
        return literal.build();
    }

    private int run(CommandSourceStack source, String alias, String[] args) {
        if (source.getSender() instanceof Player player) {
            if (chat != null && ChatCommandNames.COMMANDS.contains(alias)) {
                chat.execute(player, alias, args, UtilityCommands.COMMANDS);
            } else {
                commands.execute(player, alias, args);
            }
        }
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    /** Suggests values for {@code alias}'s arguments, adding registry entries for item, enchantment, and world slots. */
    private CommandTree.Values<CommandSourceStack> values(String alias) {
        return (source, typed, partial) -> {
            if (!(source.getSender() instanceof Player player)) {
                return java.util.List.of();
            }
            CommandSyntax.Slot slot = CommandSyntax.slot(alias, typed);
            if (slot == null) {
                return java.util.List.of();
            }
            var values = commands.suggestions(player, alias, typed, partial, slot);
            switch (slot.kind()) {
                case ITEM -> org.bukkit.Registry.ITEM.forEach(type -> {
                    if (!type.getKey().getKey().equals("air")) {
                        values.add(type.getKey().toString());
                    }
                });
                case ENCHANTMENT -> RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).forEach(enchantment ->
                        values.add(enchantment.getKey().toString()));
                case WORLD -> Bukkit.getWorlds().forEach(world -> values.add(world.getName()));
                default -> {
                    if (chat != null) values.addAll(chat.suggestions(player, alias, typed, slot));
                }
            }
            return values;
        };
    }

    private static final Set<String> VANILLA_NAMES = java.util.stream.Stream.concat(
            UtilityCommands.VANILLA_OVERRIDES.stream(), java.util.stream.Stream.of("teleport")).collect(
            java.util.stream.Collectors.toUnmodifiableSet());

    /**
     * Moonbase's version of a vanilla command name. {@code /moonbase:<name>} always runs Moonbase's command. The bare
     * name runs it only for players who type it on a server that overrides it; every other source runs
     * {@code /minecraft:<name>} unchanged, so console, command blocks, and functions keep vanilla behavior, even
     * when a player runs the function.
     * Brigadier is used directly because only the parse input tells the two names apart. Players who may run
     * Moonbase's version see its arguments; players who get vanilla on the bare name see vanilla's.
     */
    private com.mojang.brigadier.tree.LiteralCommandNode<CommandSourceStack> vanillaOverride(String alias) {
        var literal = io.papermc.paper.command.brigadier.Commands.literal(alias)
                .requires(source -> canUseVanillaName(source.getSender(), alias))
                .executes(context -> {
                    runVanillaName(context.getSource(), alias, namespaced(context.getInput()), new String[0]);
                    return com.mojang.brigadier.Command.SINGLE_SUCCESS;
                })
                .then(io.papermc.paper.command.brigadier.Commands.argument("args",
                                com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                        .requires(source -> !(source.getSender() instanceof Player player && overrides(player, alias)))
                        .suggests((context, builder) -> {
                            String remaining = builder.getRemaining();
                            String[] args = remaining.split(" ", -1);
                            var offset = builder.createOffset(builder.getStart() + remaining.lastIndexOf(' ') + 1);
                            suggestVanillaName(context.getSource(), alias, namespaced(builder.getInput()), args)
                                    .forEach(offset::suggest);
                            return offset.buildFuture();
                        })
                        .executes(context -> {
                            String raw = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "args");
                            String[] args = java.util.Arrays.stream(raw.split(" ")).filter(arg -> !arg.isEmpty())
                                    .toArray(String[]::new);
                            runVanillaName(context.getSource(), alias, namespaced(context.getInput()), args);
                            return com.mojang.brigadier.Command.SINGLE_SUCCESS;
                        }));
        CommandTree.attach(literal, alias, ARGUMENTS,
                source -> source.getSender() instanceof Player player && allowed(player, PaperUtilities.permission(alias)),
                values(alias), (context, args) -> {
                    runVanillaName(context.getSource(), alias, namespaced(context.getInput()), args);
                    return com.mojang.brigadier.Command.SINGLE_SUCCESS;
                });
        return literal.build();
    }

    static boolean namespaced(String input) {
        String command = input.startsWith("/") ? input.substring(1) : input;
        return command.regionMatches(true, 0, "moonbase:", 0, "moonbase:".length());
    }

    private boolean runsMoonbase(CommandSourceStack source, String alias, boolean namespaced) {
        return source.getSender() instanceof Player player
                && (namespaced ? allowed(player, PaperUtilities.permission(alias))
                : overrides(player, alias) && !FunctionCalls.running());
    }

    private void runVanillaName(CommandSourceStack source, String alias, boolean namespaced, String[] args) {
        if (runsMoonbase(source, alias, namespaced)) {
            commands.execute((Player) source.getSender(), alias, args);
            return;
        }
        try {
            Bukkit.dispatchCommand(source.getSender(), vanillaCommand(alias, args));
        } catch (org.bukkit.command.CommandException failed) {
            // Show vanilla's own syntax error instead of Bukkit's generic failure.
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            source.getSender().sendMessage(Component.text(String.valueOf(cause.getMessage()),
                    net.kyori.adventure.text.format.NamedTextColor.RED));
        }
    }

    private java.util.Collection<String> suggestVanillaName(CommandSourceStack source, String alias, boolean namespaced,
                                                            String[] args) {
        if (runsMoonbase(source, alias, namespaced)) {
            return java.util.List.of();
        }
        var completions = Bukkit.getCommandMap().tabComplete(source.getSender(), vanillaCommand(alias, args));
        return completions == null ? java.util.List.of() : completions;
    }

    private boolean canUseVanillaName(CommandSender sender, String alias) {
        return !(sender instanceof Player player) || overrides(player, alias)
                || allowed(player, PaperUtilities.permission(alias))
                || player.hasPermission("minecraft.command." + alias)
                || alias.equals("help") && player.hasPermission("bukkit.command.help")
                || player.hasPermission("minecraft.command." + switch (alias) {
                    case "tp" -> "teleport";
                    case "xp" -> "experience";
                    default -> alias;
                });
    }

    private boolean overrides(Player player, String alias) {
        return link.settings().overrides(alias) && allowed(player, PaperUtilities.permission(alias));
    }

    /**
     * The command a bare vanilla name runs when Moonbase does not. Paper's {@code /help} is Bukkit's, so players keep
     * it rather than the vanilla command list.
     */
    private static String vanillaCommand(String alias, String[] args) {
        String command = alias.equals("help") && Bukkit.getCommandMap().getCommand("bukkit:help") != null
                ? "bukkit:help" : "minecraft:" + alias;
        return command + (args.length == 0 ? "" : " " + String.join(" ", args));
    }

    private void registerPermission(String permission, PermissionDefault defaultValue) {
        var manager = plugin.getServer().getPluginManager();
        if (manager.getPermission(permission) == null) {
            manager.addPermission(new Permission(permission, defaultValue));
        }
    }

    private static String permission(String alias) {
        return ChatCommandNames.COMMANDS.contains(alias) ? StandaloneChat.permission(alias)
                : "moonbase.command." + UtilityCommands.canonical(alias);
    }

    boolean handlesStandaloneChat() {
        return chat != null && link.settings().utilitiesEnabled();
    }

    void standaloneChat(Player player, String message) {
        if (chat != null && player.isOnline()) {
            chat.intercept(player, message);
        }
    }

    @EventHandler
    public void dialogClick(io.papermc.paper.event.player.PlayerCustomClickEvent event) {
        String id = event.getIdentifier().asString();
        if (!id.startsWith(dev.tkkr.moonbase.utility.DialogActions.PREFIX)
                || !(event.getCommonConnection() instanceof io.papermc.paper.connection.PlayerGameConnection connection)) return;
        Player player = connection.getPlayer();
        var fields = event.getDialogResponseView();
        commands.dialogClick(player, id, (key, kind) -> {
            if (fields == null) return null;
            return kind.equals("number") ? java.util.Objects.toString(fields.getFloat(key), null) : fields.getText(key);
        }, chat, action -> plugin.relayDialogClick(player, action));
    }

    @Override public dev.tkkr.moonbase.utility.SignEditor.Target signTarget(Player player) {
        return PaperSigns.target(player);
    }

    @Override public void closeDialog(Player player) {
        player.closeDialog();
    }

    @Override public boolean dialog(Player player, String json) {
        PaperDialogs.show(player, json);
        return true;
    }

    @Override public UUID id(Player player) { return player.getUniqueId(); }
    @Override public String name(Player player) { return player.getName(); }
    @Override public Player find(String name) { return Bukkit.getPlayerExact(name); }
    @Override public Player find(UUID id) { return Bukkit.getPlayer(id); }
    @Override public java.util.List<Player> players() { return java.util.List.copyOf(Bukkit.getOnlinePlayers()); }
    @Override public boolean allowed(Player player, String permission) { return player.hasPermission(permission); }
    @Override public void unsafeLanding(Player player, String code) { plugin.relayUnsafeLanding(player, code); }
    @Override public int ping(Player player) { return player.getPing(); }
    @Override public int seaLevel(Player player) { return player.getWorld().getSeaLevel(); }
    @Override public int experienceLevel(Player player) { return player.getLevel(); }
    @Override public String biome(Player player) {
        return player.getLocation().getBlock().getBiome().getKey().getKey();
    }

    @Override public String dimension(Player player) {
        return switch (player.getWorld().getEnvironment()) {
            case NORMAL -> "overworld";
            case NETHER -> "nether";
            default -> "";
        };
    }

    @Override public long time(Player player) { return player.getWorld().getTime(); }

    @Override
    public Position position(Player player) {
        return position(player.getLocation());
    }

    private static Position position(Location location) {
        return new Position(location.getWorld().getKey().toString(), location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());
    }

    @Override
    public boolean teleport(Player player, Position position) {
        NamespacedKey key = NamespacedKey.fromString(position.world());
        World world = key == null ? null : Bukkit.getWorld(key);
        return world != null && player.teleport(new Location(world, position.x(), position.y(), position.z(),
                position.yaw(), position.pitch()), PlayerTeleportEvent.TeleportCause.PLUGIN);
    }

    @Override
    public Position spawn(Player player) {
        return position(Bukkit.getWorlds().getFirst().getSpawnLocation());
    }

    @Override
    public Position world(Player player, String name, boolean findSafeLanding) {
        World current = player.getWorld();
        World next;
        if (name.isEmpty()) {
            World.Environment environment = current.getEnvironment() == World.Environment.NETHER
                    ? World.Environment.NORMAL : World.Environment.NETHER;
            next = Bukkit.getWorlds().stream().filter(world -> world.getEnvironment() == environment)
                    .findFirst().orElse(null);
        } else {
            next = Bukkit.getWorld(name);
            if (next == null) {
                NamespacedKey key = NamespacedKey.fromString(UtilityArguments.standardWorldId(name));
                next = key == null ? null : Bukkit.getWorld(key);
            }
        }
        if (next == null) {
            return null;
        }
        Position here = position(player);
        double factor = current.getEnvironment() == next.getEnvironment() ? 1
                : next.getEnvironment() == World.Environment.NETHER ? 0.125
                : current.getEnvironment() == World.Environment.NETHER ? 8 : 1;
        Location scaled = new Location(next, here.x() * factor, here.y(), here.z() * factor, here.yaw(), here.pitch());
        if (!findSafeLanding) {
            return position(scaled);
        }
        if (!next.getWorldBorder().isInside(scaled)) {
            return null;
        }
        return UtilityArguments.nearestLanding(scaled.getBlockY(), next.getMinHeight() + 1, next.getMaxHeight() - 2,
                y -> safeAbove(scaled, scaled.getBlockX(), y, scaled.getBlockZ()));
    }

    @Override
    public Position bed(Player player) {
        Location location = player.getRespawnLocation();
        return location == null ? null : position(location);
    }

    @Override
    public Position top(Player player) {
        Location here = player.getLocation();
        var block = here.getWorld().getHighestBlockAt(here);
        return safeAbove(here, block.getX(), block.getY() + 1, block.getZ());
    }

    @Override
    public Position bottom(Player player) {
        Location here = player.getLocation();
        for (int y = here.getWorld().getMinHeight() + 1;
                y <= Math.min(here.getBlockY(), here.getWorld().getMaxHeight() - 2); y++) {
            Position destination = safeAbove(here, here.getBlockX(), y, here.getBlockZ());
            if (destination != null) {
                return destination;
            }
        }
        return null;
    }

    @Override
    public Position jump(Player player) {
        Location eye = player.getEyeLocation();
        var hit = eye.getWorld().rayTraceBlocks(eye, eye.getDirection(), 128, FluidCollisionMode.NEVER, true);
        var block = hit == null ? null : hit.getHitBlock();
        return block == null ? null : safeAbove(eye, block.getX(), block.getY() + 1, block.getZ());
    }

    private Position safeAbove(Location here, int x, int y, int z) {
        World world = here.getWorld();
        Location destination = new Location(world, x + 0.5, y, z + 0.5, here.getYaw(), here.getPitch());
        if (y <= world.getMinHeight() || y + 1 >= world.getMaxHeight() || !world.getWorldBorder().isInside(destination)) {
            return null;
        }
        Material ground = world.getBlockAt(x, y - 1, z).getType();
        var feet = world.getBlockAt(x, y, z);
        var head = world.getBlockAt(x, y + 1, z);
        return ground.isSolid() && !unsafe(ground) && feet.isPassable() && head.isPassable()
                && !feet.isLiquid() && !head.isLiquid() && !unsafe(feet.getType()) && !unsafe(head.getType())
                ? position(destination) : null;
    }

    static boolean unsafe(Material material) {
        return switch (material) {
            case MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE, CACTUS, POWDER_SNOW, FIRE, SOUL_FIRE, SWEET_BERRY_BUSH,
                    WITHER_ROSE, NETHER_PORTAL, END_PORTAL, END_GATEWAY -> true;
            default -> false;
        };
    }

    /** Half the width and the height of a standing player's hitbox. */
    private static final double HALF_WIDTH = 0.3;
    private static final double HEIGHT = 1.8;
    /** The farthest a player can fall without taking damage. */
    private static final int SAFE_FALL = 3;

    private static World world(Position position) {
        NamespacedKey key = NamespacedKey.fromString(position.world());
        return key == null ? null : Bukkit.getWorld(key);
    }

    @Override
    public boolean safe(Player player, Position destination, boolean supported) {
        World world = world(destination);
        if (world == null) {
            return true;
        }
        double x = destination.x();
        double y = destination.y();
        double z = destination.z();
        for (int chunkX = (int) Math.floor(x - HALF_WIDTH) >> 4; chunkX <= (int) Math.floor(x + HALF_WIDTH) >> 4; chunkX++) {
            for (int chunkZ = (int) Math.floor(z - HALF_WIDTH) >> 4; chunkZ <= (int) Math.floor(z + HALF_WIDTH) >> 4; chunkZ++) {
                world.getChunkAt(chunkX, chunkZ);
            }
        }
        var body = new org.bukkit.util.BoundingBox(x - HALF_WIDTH, y, z - HALF_WIDTH, x + HALF_WIDTH, y + HEIGHT, z + HALF_WIDTH);
        if (y < world.getMinHeight() || !world.getWorldBorder().isInside(new Location(world, x, y, z))
                || world.hasCollisionsIn(body)
                || blocks(world, x, y - 0.5, z, y + HEIGHT, block -> unsafe(block.getType())
                        || block.getType() == Material.LAVA || block.getType() == Material.LAVA_CAULDRON)) {
            return false;
        }
        return !supported || world.hasCollisionsIn(new org.bukkit.util.BoundingBox(x - HALF_WIDTH, y - SAFE_FALL,
                z - HALF_WIDTH, x + HALF_WIDTH, y, z + HALF_WIDTH))
                || blocks(world, x, y - SAFE_FALL, z, y, block -> block.getType() == Material.WATER
                        || block.getType() == Material.BUBBLE_COLUMN);
    }

    /** Reports whether any block a standing player's footprint covers between {@code bottom} and {@code top} matches. */
    private static boolean blocks(World world, double x, double bottom, double z, double top,
                                  java.util.function.Predicate<org.bukkit.block.Block> test) {
        for (int blockX = (int) Math.floor(x - HALF_WIDTH); blockX <= (int) Math.floor(x + HALF_WIDTH); blockX++) {
            for (int blockZ = (int) Math.floor(z - HALF_WIDTH); blockZ <= (int) Math.floor(z + HALF_WIDTH); blockZ++) {
                for (int blockY = Math.max(world.getMinHeight(), (int) Math.floor(bottom));
                        blockY <= Math.min(world.getMaxHeight() - 1, (int) Math.floor(top)); blockY++) {
                    if (test.test(world.getBlockAt(blockX, blockY, blockZ))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public Position nearestSafe(Player player, Position destination, int radius) {
        World world = world(destination);
        if (world == null) {
            return null;
        }
        Location facing = new Location(world, destination.x(), destination.y(), destination.z(), destination.yaw(),
                destination.pitch());
        return UtilityArguments.nearestSafe(facing.getBlockX(), facing.getBlockY(), facing.getBlockZ(), radius,
                UtilityCommands.LANDING_HEIGHT, world.getMinHeight() + 1, world.getMaxHeight() - 2,
                (x, y, z) -> safeAbove(facing, x, y, z));
    }

    @Override
    public String itemId(Player player, String input) {
        Material material = input.isEmpty() ? player.getInventory().getItemInMainHand().getType()
                : Material.matchMaterial(input);
        return material == null || material.isAir() || !material.isItem() ? null : material.getKey().toString();
    }

    @Override
    public boolean operation(Player player, String command, String[] args) {
        var inventory = player.getInventory();
        switch (command) {
            case "item" -> {
                String id = args.length == 0 ? null : itemId(player, args[0]);
                int amount = UtilityArguments.itemCount(args);
                if (id == null || amount == 0) {
                    return false;
                }
                Material material = Material.matchMaterial(id);
                int maxStack = material.getMaxStackSize();
                while (amount > 0) {
                    int next = Math.min(amount, maxStack);
                    var overflow = inventory.addItem(new ItemStack(material, next));
                    overflow.values().forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
                    amount -= next;
                }
            }
            case "more" -> {
                ItemStack held = inventory.getItemInMainHand();
                if (held.getType().isAir()) {
                    return false;
                }
                held.setAmount(held.getMaxStackSize());
                inventory.setItemInMainHand(held);
            }
            case "hat" -> {
                ItemStack held = inventory.getItemInMainHand();
                if (held.getType().isAir()) {
                    return false;
                }
                ItemStack previous = inventory.getHelmet();
                ItemStack hat = held.asOne();
                held.subtract();
                inventory.setItemInMainHand(held);
                inventory.setHelmet(hat);
                if (previous != null && !previous.getType().isAir()) {
                    inventory.addItem(previous).values().forEach(item ->
                            player.getWorld().dropItemNaturally(player.getLocation(), item));
                }
            }
            case "itemname" -> {
                ItemStack held = inventory.getItemInMainHand();
                if (held.getType().isAir()) {
                    return false;
                }
                held.editMeta(meta -> meta.customName(args.length == 0 ? null : Component.text(String.join(" ", args))));
            }
            case "itemlore" -> {
                ItemStack held = inventory.getItemInMainHand();
                var meta = held.getItemMeta();
                if (meta == null) {
                    return false;
                }
                var existing = meta.lore();
                var lore = UtilityArguments.lore(existing == null ? java.util.List.of() : existing, args, Component::text);
                if (lore == null) {
                    return false;
                }
                meta.lore(lore.isEmpty() ? null : lore);
                held.setItemMeta(meta);
            }
            case "enchant" -> {
                var key = args.length == 0 ? null : NamespacedKey.fromString(args[0]);
                var enchantment = key == null ? null : RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key);
                var held = inventory.getItemInMainHand();
                if (enchantment == null || args.length > 2 || held.getType().isAir()) {
                    return false;
                }
                int level = args.length == 1 ? 1 : UtilityArguments.boundedInt(args[1], 0, enchantment.getMaxLevel());
                if (level == 0) {
                    held.removeEnchantment(enchantment);
                } else if (level < 0 || !enchantment.canEnchantItem(held)
                        || held.getEnchantments().keySet().stream().anyMatch(old -> old.conflictsWith(enchantment))) {
                    return false;
                } else {
                    held.addEnchantment(enchantment, level);
                }
            }
            case "clearinventory" -> {
                if (args.length != 0) {
                    return false;
                }
                inventory.clear();
            }
            case "exp" -> {
                int amount = UtilityArguments.boundedInt(args[1], 0, 10000);
                if (amount < 0) {
                    return false;
                }
                if (args[0].equals("give")) {
                    player.giveExpLevels(amount);
                } else {
                    player.setLevel(amount);
                    player.setExp(0);
                }
            }
            case "rest" -> player.setStatistic(Statistic.TIME_SINCE_REST, 0);
            case "gamemode" -> {
                String mode = UtilityArguments.mode(args);
                if (mode.isEmpty()) {
                    return false;
                }
                player.setGameMode(GameMode.valueOf(mode.toUpperCase(java.util.Locale.ROOT)));
            }
            case "time", "day", "night" -> {
                long time = UtilityArguments.time(command, args);
                if (time < 0) {
                    return false;
                }
                player.getWorld().setTime(time % 24000);
            }
            case "weather" -> {
                var weather = UtilityArguments.Weather.parse(args);
                if (weather == null) {
                    return false;
                }
                World world = player.getWorld();
                world.setStorm(weather.rain());
                world.setThundering(weather.thunder());
                if (weather.rain()) {
                    world.setWeatherDuration(weather.ticks());
                    world.setThunderDuration(weather.ticks());
                } else {
                    world.setClearWeatherDuration(weather.ticks());
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean launchKitten(Player player) {
        Location eye = player.getEyeLocation();
        Cat kitten = eye.getWorld().spawn(eye, Cat.class, cat -> {
            cat.setPersistent(false);
            cat.setInvulnerable(true);
            cat.setAware(false);
            cat.setTamed(true);
            cat.setBaby();
            cat.setVelocity(eye.getDirection().multiply(UtilityCommands.KITTEN_SPEED));
        });
        if (!kitten.isValid()) {
            return false;
        }
        kittens.add(kitten);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            kittens.remove(kitten);
            if (kitten.isValid()) {
                Location end = kitten.getLocation();
                kitten.remove();
                end.getWorld().spawnParticle(org.bukkit.Particle.EXPLOSION, end, 1);
                end.getWorld().playSound(end, "entity.generic.explode", 1f, 1f);
            }
        }, UtilityCommands.KITTEN_FLIGHT_TICKS);
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void kittenInteraction(EntityInteractEvent event) {
        if (event.getEntity() instanceof Cat cat && kittens.contains(cat)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void kittenLanding(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Cat cat && kittens.contains(cat)) {
            event.setCancelled(true);
        }
    }

    @Override
    public boolean gameplay(Player player, String command, float value) {
        switch (command) {
            case "fly" -> {
                boolean enabled = !player.getAllowFlight();
                player.setAllowFlight(enabled);
                if (!enabled) {
                    player.setFlying(false);
                }
            }
            case "flyspeed" -> player.setFlySpeed(value);
            case "walkspeed" -> player.setWalkSpeed(value);
            case "heal" -> {
                var health = player.getAttribute(Attribute.MAX_HEALTH);
                if (health == null) {
                    return false;
                }
                player.setHealth(health.getValue());
                player.setFireTicks(0);
            }
            case "feed" -> {
                player.setFoodLevel(20);
                player.setSaturation(20);
            }
            case "repair" -> {
                ItemStack item = player.getInventory().getItemInMainHand();
                if (!(item.getItemMeta() instanceof Damageable damaged) || !damaged.hasDamage()) {
                    return false;
                }
                damaged.setDamage(0);
                item.setItemMeta(damaged);
            }
            case "extinguish" -> player.setFireTicks(0);
            case "lightning" -> {
                var bolt = player.getWorld().strikeLightningEffect(player.getLocation());
                if (!bolt.isValid()) {
                    return false;
                }
                player.damage(UtilityCommands.LIGHTNING_DAMAGE, org.bukkit.damage.DamageSource.builder(
                        org.bukkit.damage.DamageType.LIGHTNING_BOLT).withDirectEntity(bolt).build());
            }
            case "kittycannon" -> {
                return launchKitten(player);
            }
            case "lightning-sight" -> {
                Location eye = player.getEyeLocation();
                var hit = eye.getWorld().rayTraceBlocks(eye, eye.getDirection(), 128, FluidCollisionMode.NEVER, true);
                if (hit == null || hit.getHitBlock() == null) {
                    return false;
                }
                eye.getWorld().strikeLightning(hit.getHitPosition().toLocation(eye.getWorld()));
            }
            case "hover" -> {
                if (!player.getAllowFlight()) {
                    return false;
                }
                player.setFlying(true);
            }
            case "suicide" -> {
                player.damage(Float.MAX_VALUE, org.bukkit.damage.DamageSource.builder(
                        org.bukkit.damage.DamageType.GENERIC_KILL).build());
                return player.isDead() || player.getHealth() <= 0;
            }
            case "invuln" -> player.setInvulnerable(!player.isInvulnerable());
            case "enderchest" -> player.openInventory(player.getEnderChest());
            case "workbench" -> player.openInventory(MenuType.CRAFTING.create(player));
            case "anvil" -> player.openInventory(MenuType.ANVIL.create(player));
            case "grindstone" -> player.openInventory(MenuType.GRINDSTONE.create(player));
            case "stonecutter" -> player.openInventory(MenuType.STONECUTTER.create(player));
            case "cartographytable" -> player.openInventory(MenuType.CARTOGRAPHY_TABLE.create(player));
            case "smithingtable" -> player.openInventory(MenuType.SMITHING.create(player));
            case "loom" -> player.openInventory(MenuType.LOOM.create(player));
            case "wastebin" -> player.openInventory(Bukkit.createInventory(null, 54, Component.text("Wastebin")));
            default -> { return false; }
        }
        return true;
    }

    @Override
    public void environment(Player player, Gameplay previous, Gameplay next) {
        if (previous.time() != next.time()) {
            if (next.time() == Gameplay.Time.SERVER) player.resetPlayerTime();
            else player.setPlayerTime(next.time().ticks, false);
        }
        if (previous.weather() != next.weather()) {
            switch (next.weather()) {
                case SERVER -> player.resetPlayerWeather();
                case CLEAR -> player.setPlayerWeather(org.bukkit.WeatherType.CLEAR);
                case RAIN -> player.setPlayerWeather(org.bukkit.WeatherType.DOWNFALL);
            }
        }
    }

    @Override
    public void actionBar(Player player, String text) {
        player.sendActionBar(Component.text(text));
    }

    private static final java.util.List<EquipmentSlot> GEAR = java.util.List.of(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

    @Override
    public java.util.List<Gameplay.Gear> gear(Player player) {
        var result = new java.util.ArrayList<Gameplay.Gear>();
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        for (var slot : GEAR) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item == null || item.isEmpty() || !(item.getItemMeta() instanceof Damageable damage)
                    || !damage.hasDamage() || damage.isUnbreakable()) continue;
            int max = damage.hasMaxDamage() ? damage.getMaxDamage() : item.getType().getMaxDurability();
            result.add(new Gameplay.Gear(slot.name(), item.getType().getKey().toString(),
                    plain.serialize(item.effectiveName()), Math.max(0, max - damage.getDamage()), max));
        }
        return result;
    }

    @Override
    public void fullbright(Player player, boolean enabled) {
        PotionEffect effect = enabled
                ? new PotionEffect(PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION, 0, false, false, false)
                : player.getPotionEffect(PotionEffectType.NIGHT_VISION);
        if (effect == null) {
            player.sendPotionEffectChangeRemove(player, PotionEffectType.NIGHT_VISION);
        } else {
            player.sendPotionEffectChange(player, effect);
        }
    }

    @Override
    public boolean ability(Player player, String ability) {
        return ability.equals("fly") ? player.getAllowFlight() : player.isInvulnerable();
    }

    @Override
    public String current(Player player, String setting) {
        ItemStack held = player.getInventory().getItemInMainHand();
        var meta = held.getItemMeta();
        var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        return switch (setting) {
            case "gamemode" -> player.getGameMode().name().toLowerCase(java.util.Locale.ROOT);
            case "itemname" -> meta == null || meta.customName() == null ? null : plain.serialize(meta.customName());
            case "enchanted" -> Boolean.toString(!held.getEnchantments().isEmpty());
            default -> null;
        };
    }

    @Override
    public void mentionSound(Player player) {
        player.playSound(player.getLocation(), "block.note_block.pling", 1f, 1f);
    }

    @Override
    public void afkChanged(Player player, boolean away) {
        updateSleep(player.getWorld(), player.getUniqueId(), away);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void changedWorld(PlayerChangedWorldEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (commands.away(id)) {
            updateSleep(event.getFrom(), id, false);
            afkChanged(event.getPlayer(), true);
        }
    }

    private void updateSleep(org.bukkit.World world, UUID id, boolean away) {
        try {
            PaperSleep.change(world, id, away);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            plugin.getLogger().warning("Could not update the AFK sleep count in " + world.getName() + ": " + unavailable);
        }
    }

    @EventHandler
    public void commandInput(PlayerCommandPreprocessEvent event) {
        String message = event.getMessage();
        if (message.startsWith("/")) commands.commandInput(event.getPlayer(), message.substring(1));
    }

    @EventHandler
    public void input(PlayerInputEvent event) {
        commands.movementInput(event.getPlayer(), movement(event.getPlayer(), event.getInput()));
    }

    @Override
    public Movement movement(Player player) {
        return movement(player, player.getCurrentInput());
    }

    private static Movement movement(Player player, org.bukkit.Input input) {
        return Movement.of(input.isForward(), input.isBackward(), input.isLeft(), input.isRight(),
                input.isJump(), input.isSneak(), player.isFlying() || player.isInWater() || player.isInLava());
    }

    @Override
    public long idleMillis(Player player) {
        return player.getIdleDuration().toMillis();
    }

    @Override
    public PlayerStats stats(Player player) {
        long centimetres = (long) player.getStatistic(Statistic.WALK_ONE_CM)
                + player.getStatistic(Statistic.SPRINT_ONE_CM) + player.getStatistic(Statistic.CROUCH_ONE_CM);
        return new PlayerStats(player.getStatistic(Statistic.DEATHS), player.getStatistic(Statistic.PLAYER_KILLS),
                player.getStatistic(Statistic.MOB_KILLS), centimetres / 100, player.getStatistic(Statistic.JUMP));
    }

    private final AdventureAlert<Player> alerts = new AdventureAlert<>();

    @Override public void alert(String id, Alert.Frame frame) {
        alerts.update(id, frame, Bukkit.getOnlinePlayers(), player -> true);
    }

    @Override public boolean sit(Player player) {
        return !concealed(player) && seats.sit(player, null, link.settings().utilities());
    }

    @EventHandler(ignoreCancelled = true)
    public void seatMount(EntityMountEvent event) {
        // The seat is registered only after its intended rider has mounted.
        if (seats.owns(event.getMount()) || seats.owns(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void seatTeleport(EntityTeleportEvent event) {
        if (seats.owns(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void sitOnBlock(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() == EquipmentSlot.HAND && event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                && !player.isSneaking() && player.getInventory().getItemInMainHand().isEmpty()
                && player.getInventory().getItemInOffHand().isEmpty() && !concealed(player)
                && commands.gameplayEnabled(player, "sitting")
                && seats.sit(player, event.getClickedBlock(), link.settings().utilities())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void consumed(PlayerItemConsumeEvent event) {
        if (event.getHand() == EquipmentSlot.HAND) refill(event.getPlayer(), event.getItem());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void used(PlayerInteractEvent event) {
        if (event.getHand() == EquipmentSlot.HAND && event.getAction().isRightClick()
                && event.useItemInHand() != org.bukkit.event.Event.Result.DENY && event.getItem() != null
                && !event.getItem().getType().isBlock()) refill(event.getPlayer(), event.getItem());
    }

    // The event runs before vanilla consumes the item. Never overwrite a slot or recreate the consumed stack.
    private void refill(Player player, ItemStack item) {
        if (item.getAmount() != 1 || item.getMaxStackSize() <= 1 || player.getGameMode() == GameMode.CREATIVE
                || !commands.gameplayEnabled(player, "refill")) return;
        int slot = player.getInventory().getHeldItemSlot();
        ItemStack match = item.clone();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isDead() || player.getGameMode() == GameMode.CREATIVE
                    || player.getGameMode() == GameMode.SPECTATOR || !commands.gameplayEnabled(player, "refill")) return;
            var inventory = player.getInventory();
            if (inventory.getHeldItemSlot() != slot || !inventory.getItemInMainHand().isEmpty()) return;
            for (int i = 9; i < 36; i++) {
                var stack = inventory.getItem(i);
                if (stack != null && stack.isSimilar(match)) {
                    ItemStack replacement = stack.clone();
                    inventory.setItem(i, null);
                    inventory.setItem(slot, replacement);
                    return;
                }
            }
        });
    }

    // Left clicks in air may arrive cancelled by vanilla prediction.
    @EventHandler
    public void powerTool(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND || player.getGameMode() == GameMode.SPECTATOR
                || !event.getAction().isLeftClick()) {
            return;
        }
        if (commands.usePowerTool(player, command -> player.chat("/" + command),
                item -> plugin.relayPowerTool(player, item))) {
            event.setCancelled(true);
        }
    }

    @Override public boolean command(Player player, String command) { return player.performCommand(command); }

    String action(Player player, BackendActions.Type type, String value) {
        if (!link.settings().utilitiesEnabled()) {
            return null;
        }
        return switch (type) {
            case POWERTOOL_RUN -> {
                player.chat("/" + value);
                yield "";
            }
            case COMMAND -> !allowed(player, "moonbase.sudo.exempt") && command(player, value) ? "" : null;
            case VANISH -> {
                if (Boolean.parseBoolean(value)) commands.beforeVanish(player);
                setVanished(player, Boolean.parseBoolean(value));
                yield "";
            }
            default -> commands.teleportAction(player, type, value);
        };
    }

    @Override
    public String eligibleUnlimitedItem(Player player, String name) {
        Material material = name.isEmpty() ? player.getInventory().getItemInMainHand().getType() : Material.matchMaterial(name);
        return material != null && material.isBlock() && material.isItem() && !material.isAir()
                ? material.getKey().toString() : null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void refillPlacedItem(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        ItemStack before = event.getItemInHand();
        if (!event.canBuild() || player.getGameMode() == GameMode.CREATIVE) return;
        if (before.hasItemMeta() || !commands.isUnlimited(player, before.getType().getKey().toString())) {
            if (event.getHand() == EquipmentSlot.HAND) refill(player, before);
            return;
        }
        before = before.clone();
        int slot = event.getHand() == EquipmentSlot.OFF_HAND ? 40 : player.getInventory().getHeldItemSlot();
        ItemStack original = before;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            ItemStack after = player.getInventory().getItem(slot);
            if (after != null && after.isSimilar(original) && after.getAmount() == original.getAmount() - 1
                    || (after == null || after.getType().isAir()) && original.getAmount() == 1) {
                player.getInventory().setItem(slot, original);
            }
        });
    }

    @Override
    public void inventory(Player viewer, Player target) {
        var holder = new ReadOnlyInventory();
        holder.inventory = Bukkit.createInventory(holder, 54, Component.text(target.getName() + " — inventory"));
        var contents = target.getInventory().getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (contents[slot] != null) {
                holder.inventory.setItem(slot, contents[slot].clone());
            }
        }
        viewer.openInventory(holder.inventory);
    }

    @EventHandler
    public void inventoryClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ReadOnlyInventory) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void inventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ReadOnlyInventory) {
            event.setCancelled(true);
        }
    }

    private static final class ReadOnlyInventory implements InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    @Override
    public boolean vanish(Player player) {
        boolean hidden = !vanished.contains(id(player));
        setVanished(player, hidden);
        if (chat != null) chat.visibilityChanged(player, hidden);
        Component message = Component.translatable(hidden ? "multiplayer.player.left" : "multiplayer.player.joined",
                net.kyori.adventure.text.format.NamedTextColor.YELLOW, player.displayName());
        Bukkit.getConsoleSender().sendMessage(message);
        var notified = chat == null ? Set.<UUID>of() : chat.friendPresence(id(player), name(player), !hidden);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.equals(player) && !notified.contains(id(viewer)) && receives(viewer, hidden ? "leaves" : "joins")) {
                viewer.sendMessage(message);
            }
        }
        return hidden;
    }

    @Override
    public boolean concealed(Player player) {
        return coverage.concealed(id(player));
    }

    @Override
    public boolean vanished(Player player) {
        return vanished.contains(id(player));
    }

    private void setVanished(Player player, boolean hidden) {
        if (hidden) seats.remove(player);
        if (hidden) {
            vanished.add(id(player));
            // Other plugins read the conventional Bukkit metadata key to detect vanish.
            player.setMetadata("vanished", new FixedMetadataValue(plugin, true));
        } else {
            vanished.remove(id(player));
            player.removeMetadata("vanished", plugin);
        }
        pending.remove(id(player));
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            applyVisibility(viewer, player);
        }
        coverage.changed(player, hidden);
    }

    @Override
    public boolean canSee(Player viewer, Player target) {
        return viewer.equals(target) || (!pending.contains(id(target)) && viewer.canSee(target)
                && (!vanished.contains(id(target)) || viewer.hasPermission(VANISH_SEE)));
    }

    /**
     * Hides an arriving player before other plugins handle the join. On a linked server, everyone arrives hidden until
     * the proxy says whether they are vanished, and is shown after five seconds if it does not. On a standalone
     * server, a player with the join-vanished permission is vanished.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void joinVanished(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID id = id(player);
        if (link.holdsArrivals()) {
            pending.add(id);
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                applyVisibility(viewer, player);
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (Bukkit.getPlayer(id) == player && pending.contains(id)) {
                    setVanished(player, vanished.contains(id));
                }
            }, 100);
        } else if (commands.joinsVanished() && player.hasPermission(UtilityCommands.VANISH_JOIN)) {
            setVanished(player, true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void hideVanishedJoin(PlayerJoinEvent event) {
        if (pending.contains(id(event.getPlayer()))) {
            event.joinMessage(null);
        } else if (vanished.contains(id(event.getPlayer()))) {
            event.joinMessage(null);
            commands.joinedVanished(event.getPlayer());
        } else if (chat != null && filtered(event.getPlayer(), event.joinMessage(), true)) {
            event.joinMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void hideVanishedQuit(PlayerQuitEvent event) {
        if (coverage.concealed(id(event.getPlayer()))) {
            event.quitMessage(null);
        } else if (chat != null && filtered(event.getPlayer(), event.quitMessage(), false)) {
            event.quitMessage(null);
        }
    }

    private boolean receives(Player player, String key) {
        return chat == null ? commands.receives(id(player), key) : chat.receives(id(player), key);
    }

    private boolean filtered(Player player, Component message, boolean joined) {
        if (message == null) return false;
        var notified = chat.friendPresence(id(player), name(player), joined);
        String key = joined ? "joins" : "leaves";
        if (notified.isEmpty() && Bukkit.getOnlinePlayers().stream().allMatch(viewer -> receives(viewer, key))) {
            return false;
        }
        Bukkit.getConsoleSender().sendMessage(message);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!notified.contains(id(viewer)) && receives(viewer, key)) {
                viewer.sendMessage(message);
            }
        }
        return true;
    }

    /** Shows a vanished player's advancement announcement only to the console and players who can see them. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void hideVanishedAdvancement(PlayerAdvancementDoneEvent event) {
        Player player = event.getPlayer();
        Component message = event.message();
        if (message != null && !coverage.concealed(id(player)) && link.settings().relayAdvancements()) {
            plugin.relayAdvancement(player, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(message));
        }
        if (message == null || (!coverage.concealed(id(player))
                && Bukkit.getOnlinePlayers().stream().allMatch(viewer -> receives(viewer, "advancements")))) {
            return;
        }
        event.message(null);
        Bukkit.getConsoleSender().sendMessage(message);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (canSee(viewer, player) && receives(viewer, "advancements")) {
                viewer.sendMessage(message);
            }
        }
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        commands.connected(player);
        if (chat != null) {
            chat.joined(player);
        }
        for (UUID hidden : java.util.stream.Stream.concat(vanished.stream(), pending.stream()).toList()) {
            Player target = find(hidden);
            if (target != null) {
                applyVisibility(player, target);
                // The joining player's locator bar connected to everyone before they were hidden from them.
                coverage.refreshWaypoint(target);
            }
        }
    }

    private void applyVisibility(Player viewer, Player target) {
        if (viewer.equals(target)) {
            return;
        }
        if (pending.contains(id(target)) || vanished.contains(id(target)) && !viewer.hasPermission(VANISH_SEE)) {
            viewer.hidePlayer(plugin, target);
        } else {
            viewer.showPlayer(plugin, target);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void combat(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player victim && event.getFinalDamage() > 0
                && event.getDamageSource().getCausingEntity() instanceof Player attacker && !attacker.isDead()) {
            commands.combatHit(attacker, victim);
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        seats.remove(event.getPlayer());
        if (!Bukkit.isStopping() && !event.getPlayer().isDead()) commands.combatLogout(event.getPlayer());
        commands.disconnected(event.getPlayer());
        if (chat != null) {
            chat.disconnected(event.getPlayer());
        }
    }

    /** Forgets vanish after every plugin has handled the quit, so they all see the player as vanished. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void forgetVanish(PlayerQuitEvent event) {
        event.getPlayer().removeMetadata("vanished", plugin);
        coverage.quit(event.getPlayer());
        vanished.remove(id(event.getPlayer()));
        pending.remove(id(event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void death(PlayerDeathEvent event) {
        seats.remove(event.getPlayer());
        commands.died(event.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void deathNotice(PlayerDeathEvent event) {
        if (!event.getShowDeathMessages()) {
            return;
        }
        var message = event.deathMessage();
        if (link.settings().relayDeaths() && message != null && coverage.publicDeath(event.getEntity(), message)) {
            plugin.relayDeath(event.getEntity(), net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(message));
        }
        if (message == null || Bukkit.getOnlinePlayers().stream().allMatch(viewer -> receives(viewer, "deaths"))) {
            return;
        }
        if (event.deathScreenMessageOverride() == null) {
            event.deathScreenMessageOverride(message);
        }
        event.deathMessage(null);
        var team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(event.getEntity().getName());
        if (team == null || team.getOption(org.bukkit.scoreboard.Team.Option.DEATH_MESSAGE_VISIBILITY)
                == org.bukkit.scoreboard.Team.OptionStatus.ALWAYS) {
            Bukkit.getConsoleSender().sendMessage(message);
        }
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (receives(viewer, "deaths") && PaperVanishCoverage.deathVisible(team, event.getEntity(), viewer)) {
                viewer.sendMessage(message);
            }
        }
    }

    void close() {
        seats.close();
        kittens.forEach(Cat::remove);
        kittens.clear();
        unregisterTab.run();
        if (chat != null) {
            chat.close();
        }
        commands.close();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void blockCombatTeleport(PlayerTeleportEvent event) {
        if (commands.combatBlocked(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void blockCombatPortal(org.bukkit.event.player.PlayerPortalEvent event) {
        blockCombatTeleport(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        commands.recordPrevious(event.getPlayer(), position(event.getFrom()));
    }

    @Override
    public void schedule(long millis, Runnable task) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTaskLater(plugin, task, Math.max(1, (millis + 49) / 50));
        }
    }

    @Override
    public void message(Player player, String prefix, String template, Map<String, String> values) {
        TagResolver replacements = TagResolver.resolver(values.entrySet().stream()
                .map(value -> Placeholder.unparsed(value.getKey(), value.getValue())).toList());
        player.sendMessage(MINI.deserialize(prefix).append(MINI.deserialize(ClickArguments.inline(template, values), replacements)));
    }
}

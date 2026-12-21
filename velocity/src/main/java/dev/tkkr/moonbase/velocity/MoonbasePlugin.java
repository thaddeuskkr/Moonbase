package dev.tkkr.moonbase.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.PluginDescription;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.ChatRouter;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import dev.tkkr.moonbase.core.service.LocalMessageTransport;
import dev.tkkr.moonbase.core.service.MessageTransport;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.placeholder.MiniPlaceholderResolver;
import dev.tkkr.moonbase.utility.FileMailStore;
import dev.tkkr.moonbase.utility.GroupVoice;
import dev.tkkr.moonbase.utility.MailStore;
import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.utility.TeleportPreferences;
import dev.tkkr.moonbase.velocity.command.CommandRegistrar;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import dev.tkkr.moonbase.velocity.config.ConfigReloadResult;
import dev.tkkr.moonbase.velocity.delivery.VelocityDeliveryService;
import dev.tkkr.moonbase.velocity.discord.DiscordIntegration;
import dev.tkkr.moonbase.velocity.discord.DiscordMessages;
import dev.tkkr.moonbase.velocity.integration.ChatWarningSuppression;
import dev.tkkr.moonbase.velocity.integration.PlasmoVoiceVanishIntegration;
import dev.tkkr.moonbase.velocity.integration.TabVanishIntegration;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.link.ConfigAuthority;
import dev.tkkr.moonbase.velocity.link.NetworkActivity;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import dev.tkkr.moonbase.velocity.link.SignedInputBridge;
import dev.tkkr.moonbase.velocity.listener.ChatListener;
import dev.tkkr.moonbase.velocity.listener.CommandRestrictionListener;
import dev.tkkr.moonbase.velocity.listener.PlayerLifecycleListener;
import dev.tkkr.moonbase.velocity.listener.VanillaCommandBypassListener;
import dev.tkkr.moonbase.velocity.service.AnnouncementService;
import dev.tkkr.moonbase.velocity.service.CoordinateService;
import dev.tkkr.moonbase.velocity.service.ExternalPlaceholderService;
import dev.tkkr.moonbase.velocity.service.ItemLinkService;
import dev.tkkr.moonbase.velocity.service.MailService;
import dev.tkkr.moonbase.velocity.service.MentionCompletions;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.PlayerFormattingService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.state.ConversationTracker;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;
import dev.tkkr.moonbase.velocity.storage.ActivityStore;
import dev.tkkr.moonbase.velocity.storage.FileActivityStore;
import dev.tkkr.moonbase.velocity.storage.FileSocialRepository;
import dev.tkkr.moonbase.velocity.storage.FileTeleportPreferenceStore;
import dev.tkkr.moonbase.velocity.storage.MariaDbActivityStore;
import dev.tkkr.moonbase.velocity.storage.MariaDbMailStore;
import dev.tkkr.moonbase.velocity.storage.MariaDbSocialRepository;
import dev.tkkr.moonbase.velocity.storage.MariaDbTeleportPreferenceStore;
import dev.tkkr.moonbase.velocity.storage.TeleportPreferenceStore;
import dev.tkkr.moonbase.velocity.transport.RabbitMessageTransport;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

@Plugin(
        id = "moonbase",
        name = "Moonbase",
        version = BuildInfo.VERSION,
        description = "Velocity-led, cross-server channel chat",
        authors = {"tkkr"},
        dependencies = {
                @Dependency(id = "luckperms"),
                @Dependency(id = "libertybans"),
                @Dependency(id = "miniplaceholders", optional = true),
                @Dependency(id = "packetevents", optional = true),
                @Dependency(id = "plasmovoice", optional = true),
                @Dependency(id = "pv-addon-groups", optional = true),
                @Dependency(id = "tab", optional = true)
        }
)
public final class MoonbasePlugin {
    private record InfrastructureSnapshot(
            String instanceId,
            boolean backendLinkEnabled,
            String backendLinkBindHost,
            int backendLinkPort,
            boolean mariadbEnabled,
            boolean mariadbFallbackToMemory,
            String mariadbJdbcUrl,
            String mariadbUsername,
            String mariadbPassword,
            String mariadbTablePrefix,
            int mariadbMaximumPoolSize,
            int mariadbMinimumIdle,
            long mariadbConnectionTimeoutMillis,
            long mariadbValidationTimeoutMillis,
            long mariadbIdleTimeoutMillis,
            long mariadbMaxLifetimeMillis,
            long mariadbConnectTimeoutMillis,
            long mariadbSocketTimeoutMillis,
            int mariadbWorkerThreads,
            int mariadbMaxQueuedOperations,
            boolean rabbitmqEnabled,
            boolean rabbitmqFallbackToLocal,
            String rabbitmqUri,
            String rabbitmqExchange,
            String rabbitmqQueuePrefix,
            long rabbitmqPublishConfirmTimeoutMillis
    ) {
        private static InfrastructureSnapshot from(AppConfig config) {
            return new InfrastructureSnapshot(
                    config.instanceId,
                    config.backendLink.enabled,
                    config.backendLink.bindHost,
                    config.backendLink.port,
                    config.mariadb.enabled,
                    config.mariadb.fallbackToMemory,
                    config.mariadb.jdbcUrl,
                    config.mariadb.username,
                    config.mariadb.password,
                    config.mariadb.tablePrefix,
                    config.mariadb.maximumPoolSize,
                    config.mariadb.minimumIdle,
                    config.mariadb.connectionTimeoutMillis,
                    config.mariadb.validationTimeoutMillis,
                    config.mariadb.idleTimeoutMillis,
                    config.mariadb.maxLifetimeMillis,
                    config.mariadb.connectTimeoutMillis,
                    config.mariadb.socketTimeoutMillis,
                    config.mariadb.workerThreads,
                    config.mariadb.maxQueuedOperations,
                    config.rabbitmq.enabled,
                    config.rabbitmq.fallbackToLocal,
                    config.rabbitmq.uri,
                    config.rabbitmq.exchange,
                    config.rabbitmq.queuePrefix,
                    config.rabbitmq.publishConfirmTimeoutMillis);
        }

        private List<String> changed(AppConfig config) {
            InfrastructureSnapshot next = from(config);
            ArrayList<String> changed = new ArrayList<>();
            if (!Objects.equals(instanceId, next.instanceId)) {
                changed.add("instance-id");
            }
            if (backendLinkEnabled != next.backendLinkEnabled || backendLinkPort != next.backendLinkPort
                    || !Objects.equals(backendLinkBindHost, next.backendLinkBindHost)) {
                changed.add("backend-link");
            }
            if (mariadbEnabled != next.mariadbEnabled
                    || mariadbFallbackToMemory != next.mariadbFallbackToMemory
                    || !Objects.equals(mariadbJdbcUrl, next.mariadbJdbcUrl)
                    || !Objects.equals(mariadbUsername, next.mariadbUsername)
                    || !Objects.equals(mariadbPassword, next.mariadbPassword)
                    || !Objects.equals(mariadbTablePrefix, next.mariadbTablePrefix)
                    || mariadbMaximumPoolSize != next.mariadbMaximumPoolSize
                    || mariadbMinimumIdle != next.mariadbMinimumIdle
                    || mariadbConnectionTimeoutMillis != next.mariadbConnectionTimeoutMillis
                    || mariadbValidationTimeoutMillis != next.mariadbValidationTimeoutMillis
                    || mariadbIdleTimeoutMillis != next.mariadbIdleTimeoutMillis
                    || mariadbMaxLifetimeMillis != next.mariadbMaxLifetimeMillis
                    || mariadbConnectTimeoutMillis != next.mariadbConnectTimeoutMillis
                    || mariadbSocketTimeoutMillis != next.mariadbSocketTimeoutMillis
                    || mariadbWorkerThreads != next.mariadbWorkerThreads
                    || mariadbMaxQueuedOperations != next.mariadbMaxQueuedOperations) {
                changed.add("mariadb");
            }
            if (rabbitmqEnabled != next.rabbitmqEnabled
                    || rabbitmqFallbackToLocal != next.rabbitmqFallbackToLocal
                    || !Objects.equals(rabbitmqUri, next.rabbitmqUri)
                    || !Objects.equals(rabbitmqExchange, next.rabbitmqExchange)
                    || !Objects.equals(rabbitmqQueuePrefix, next.rabbitmqQueuePrefix)
                    || rabbitmqPublishConfirmTimeoutMillis != next.rabbitmqPublishConfirmTimeoutMillis) {
                changed.add("rabbitmq");
            }
            return List.copyOf(changed);
        }
    }

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDirectory;
    private final ExecutorService executor;
    private final String version;

    private ConfigAuthority configAuthority;
    private NetworkUtilities networkUtilities;
    private DiscordIntegration discord;
    private NetworkActivity networkActivity;
    /** The activity store until {@link #networkActivity}, which closes it, takes it over. */
    private ActivityStore activityStore;
    private MailService mail;
    private AnnouncementService announcements;
    private SocialRepository repository;
    private MessageTransport transport;
    private ItemLinkService itemLinks;
    private CoordinateService coordinates;
    private ExternalPlaceholderService placeholders;
    private ChannelRegistry channels;
    private VelocityAccessController access;
    private CommandRestrictionListener commandRestrictions;
    private PlayerStateService states;
    private VelocityDeliveryService delivery;
    private ScheduledTask globalChatFlush;
    private MentionCompletions mentionCompletions;
    private ScheduledTask mentionFlush;
    private GroupVoice voice;
    private ScheduledTask voiceRefresh;
    private Runnable unregisterTab;
    private Runnable unregisterAfk;
    private Runnable unregisterPlasmoVoice;
    private Runnable unregisterChatWarningSuppression;
    private volatile boolean suppressUnsecuredChatWarning;
    private VelocityChatService chat;
    private NetworkMessageService networkMessages;
    private ResponseService responses;
    private SocialSpyService spies;
    private CommandRegistrar commandRegistrar;
    private InfrastructureSnapshot infrastructure;
    private final List<Object> registeredRuntimeListeners = new ArrayList<>();
    private final AtomicBoolean reloading = new AtomicBoolean();
    private volatile boolean ready;

    @Inject
    public MoonbasePlugin(
            ProxyServer proxy,
            Logger logger,
            @DataDirectory Path dataDirectory,
            ExecutorService executor,
            PluginDescription pluginDescription
    ) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.executor = executor;
        this.version = pluginDescription.getVersion().orElseThrow(() ->
                new IllegalStateException("Moonbase plugin metadata does not contain a version"));
    }

    @Subscribe
    public void onInitialize(ProxyInitializeEvent event) {
        try {
            AppConfig config = new ConfigLoader().load(dataDirectory);
            MoonbaseLog linkLog = new MoonbaseLog(logger::info, logger::warn);
            if (config.backendLink.enabled) {
                configAuthority = new ConfigAuthority(proxy, config, linkLog);
            } else {
                logger.info("Moonbase backend link is disabled. Backends run standalone, and network utilities "
                        + "(/tpa, /vanish, /back across servers) are unavailable. Enable backend-link in config.yml to link them.");
            }
            channels = new ChannelRegistry(config.channelDefinitions());
            repository = createRepository(config);
            responses = new ResponseService(
                    config.formats.responsePrefix, config.messages);
            access = new VelocityAccessController(proxy, config.libertyBans.failClosed);
            states = new PlayerStateService(repository, channels, config.defaultChannel,
                    repository instanceof MariaDbSocialRepository);
            ChatRouter router = new ChatRouter(
                    channels, access, states, config.policy(), Clock.systemUTC(),
                    Permissions.BYPASS_CHANNEL_RESTRICTIONS);
            transport = new LoggingMessageTransport(createTransport(config), logger);
            spies = new SocialSpyService();
            PlayerFormattingService formatting = new PlayerFormattingService();
            delivery = new VelocityDeliveryService(
                    proxy, channels, access::hasPermission, config.formats, config.notifications,
                    config.mentions, config.itemLinks, config.coordinates,
                    formatting, states, spies, config.chat.clearLines,
                    java.time.Duration.ofMillis(config.chat.maxDeliveryAgeMillis), responses);
            registerRuntimeListener(delivery);
            globalChatFlush = proxy.getScheduler().buildTask(this, delivery::flushGlobalChat)
                    .repeat(java.time.Duration.ofMillis(100)).schedule();
            announcements = new AnnouncementService(proxy, this, logger,
                    (viewer, target) -> networkUtilities == null || networkUtilities.canSee(viewer, target),
                    config.announcements.settings());
            delivery.onAlert(message -> {
                var service = announcements;
                if (service != null) service.alert(message, responses);
            });
            transport.start(delivery::deliver);

            ConversationTracker conversations = delivery.conversations();
            itemLinks = new ItemLinkService(proxy, config.itemLinks);
            coordinates = new CoordinateService(proxy, config.coordinates);
            placeholders = new ExternalPlaceholderService(config.externalPlaceholders,
                    delivery::placeholderTemplates, loadMiniPlaceholders(), executor);
            chat = new VelocityChatService(
                    proxy, router, transport, conversations, itemLinks, coordinates, placeholders, formatting,
                    responses,
                    config.chat.maxPendingMessagesPerSender,
                    java.time.Duration.ofMillis(config.chat.maxMessageAgeMillis));
            networkMessages = new NetworkMessageService(
                    transport, itemLinks, coordinates, placeholders, formatting);

            ActivityStore activity = createActivityStore(config);
            activityStore = activity;
            mail = new MailService(proxy, createMailStore(config), activity, chat, responses, logger,
                    config.utilities.settings());
            registerRuntimeListener(mail);

            mentionCompletions = new MentionCompletions(proxy::getAllPlayers, chat::canSee, config.mentions);
            registerRuntimeListener(mentionCompletions);
            mentionFlush = proxy.getScheduler().buildTask(this, mentionCompletions::flush)
                    .repeat(java.time.Duration.ofMillis(250)).schedule();

            voice = GroupVoice.start(repository, logger::warn);
            if (repository instanceof MariaDbSocialRepository) {
                voiceRefresh = proxy.getScheduler().buildTask(this, voice::refresh)
                        .repeat(java.time.Duration.ofSeconds(5)).schedule();
            }
            commandRegistrar = new CommandRegistrar(this, proxy, version, mentionCompletions::suggest, voice);
            commandRegistrar.network(() -> networkUtilities);
            commandRegistrar.diagnostics(() -> configAuthority, dataDirectory);
            commandRegistrar.discord(() -> discord);
            states.configurePreferences(config.utilities.settings().preferencesOff(), id -> {
                if (networkUtilities != null) {
                    networkUtilities.syncPreferences(id);
                }
            });
            commandRegistrar.register(
                    proxy, channels, states, repository, chat, access, networkMessages, spies,
                    responses, mail, config, this::reloadConfig);

            registerRuntimeListener(itemLinks);
            registerRuntimeListener(coordinates);
            registerRuntimeListener(placeholders);
            registerRuntimeListener(new ChatListener(chat, states, responses));
            TeleportPreferenceStore preferences = configAuthority == null ? null : createTeleportPreferences(config);
            if (configAuthority != null) {
                networkUtilities = new NetworkUtilities(proxy, this, access, responses, config, activity,
                        preferences, linkLog, configAuthority, dataDirectory, states);
                networkUtilities.dialogHandler(commandRegistrar::dialogClick);
                registerRuntimeListener(networkUtilities);
                registerRuntimeListener(new SignedInputBridge(proxy, networkUtilities));
                chat.visibility(networkUtilities::canSee);
                if (proxy.getPluginManager().isLoaded("tab")) {
                    unregisterAfk = dev.tkkr.moonbase.utility.TabAfk.register(
                            id -> proxy.getPlayer(id).map(networkUtilities::away).orElse(false), logger::warn);
                    try {
                        unregisterTab = TabVanishIntegration.register(proxy, networkUtilities);
                    } catch (LinkageError | RuntimeException unavailable) {
                        logger.warn("Moonbase could not register TAB vanish detection", unavailable);
                    }
                }
                if (proxy.getPluginManager().isLoaded("plasmovoice")) {
                    try {
                        unregisterPlasmoVoice = PlasmoVoiceVanishIntegration.register(networkUtilities);
                    } catch (LinkageError | RuntimeException unavailable) {
                        logger.warn("Moonbase could not report vanish to Plasmo Voice", unavailable);
                    }
                }
            }
            networkActivity = new NetworkActivity(proxy, this, activity, access, responses,
                    (viewer, target) -> networkUtilities == null || networkUtilities.canSee(viewer, target),
                    target -> networkUtilities != null && networkUtilities.hidden(target), logger, config, networkUtilities);
            activityStore = null;
            registerRuntimeListener(networkActivity);
            commandRestrictions = new CommandRestrictionListener(CommandRestrictionListener.owners(proxy),
                    access::hasPermission, config.commandRestrictions.settings());
            PlayerLifecycleListener lifecycle = new PlayerLifecycleListener(
                    this, proxy, logger, states, conversations, spies, chat,
                    networkMessages, responses, player -> networkUtilities != null && networkUtilities.hidden(player));
            lifecycle.groupVoice(voice, player -> access.hasPermission(player, Permissions.command("group"))
                    && !commandRestrictions.blocksMoonbase(player, "group"));
            registerRuntimeListener(lifecycle);
            if (networkUtilities != null) {
                MentionCompletions completions = mentionCompletions;
                networkUtilities.onVisibilityChange((player, vanished) -> {
                    if (vanished && voice != null) voice.disconnect(player.getUniqueId());
                    lifecycle.visibilityChanged(player, vanished);
                    completions.visibilityChanged();
                });
            }
            registerRuntimeListener(new VanillaCommandBypassListener(
                    proxy, chat, states, responses));
            registerRuntimeListener(commandRestrictions);
            proxy.getAllPlayers().forEach(lifecycle::loadExisting);
            proxy.getAllPlayers().forEach(mentionCompletions::loadExisting);

            if (proxy.getPluginManager().isLoaded("packetevents")) {
                try {
                    unregisterChatWarningSuppression = ChatWarningSuppression.register(
                            () -> suppressUnsecuredChatWarning);
                } catch (LinkageError | RuntimeException unavailable) {
                    logger.warn("Moonbase could not register its PacketEvents chat warning listener", unavailable);
                }
            }
            configureChatWarningSuppression(config.chat.suppressUnsecuredChatWarning);
            discord = new DiscordIntegration(proxy, delivery, player -> networkUtilities != null && networkUtilities.hidden(player),
                    logger, dataDirectory, responses, activity, networkUtilities);
            discord.messaging(new DiscordMessages(access::linkedSender, chat, mail,
                    config.commandRestrictions.settings()));
            delivery.onPrivateNotice(discord::notifyPlayer);
            mail.onDelivery(discord::notifyPlayer);
            discord.configure(config.discord);
            chat.onPublished(discord::observer);
            networkMessages.onBroadcast(discord::observer);
            networkMessages.onPresence(discord::presence);
            if (networkUtilities != null) {
                networkUtilities.onDeath(discord::death);
                networkUtilities.onAdvancement(discord::advancement);
            }
            infrastructure = InfrastructureSnapshot.from(config);
            ready = true;
            logger.info("Moonbase {} started with {} channels, {} storage, and {} transport",
                    version, channels.all().size(), repository.getClass().getSimpleName(),
                    transport.getClass().getSimpleName());
            logger.info("Moonbase utilities are {}; optional integrations: TAB {}, MiniPlaceholders {}, PacketEvents {}, Plasmo Voice {}",
                    config.utilities.enabled ? "enabled" : "disabled (utilities.enabled in config.yml)",
                    present("tab"), present("miniplaceholders"), present("packetevents"), present("plasmovoice"));
        } catch (Exception error) {
            cleanupRuntime();
            logger.error("Moonbase could not start. Any partially initialized runtime was rolled back.", error);
        }
    }

    private String present(String plugin) {
        return proxy.getPluginManager().isLoaded(plugin) ? "found" : "not installed";
    }

    private void registerRuntimeListener(Object listener) {
        registeredRuntimeListeners.add(listener);
        proxy.getEventManager().register(this, listener);
    }

    private void configureChatWarningSuppression(boolean enabled) {
        suppressUnsecuredChatWarning = enabled;
        if (enabled && unregisterChatWarningSuppression == null) {
            logger.warn("Chat warning suppression requires PacketEvents 2.15.0 or later on Velocity");
        }
    }

    private MiniPlaceholderResolver loadMiniPlaceholders() {
        Object plugin = proxy.getPluginManager().getPlugin("miniplaceholders")
                .flatMap(PluginContainer::getInstance).orElse(null);
        if (plugin != null) {
            try {
                return new MiniPlaceholderResolver(plugin.getClass().getClassLoader());
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                logger.warn("Moonbase could not load the MiniPlaceholders API", unavailable);
            }
        }
        return null;
    }

    private CompletionStage<ConfigReloadResult> reloadConfig() {
        if (!ready) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Moonbase is not ready"));
        }
        if (!reloading.compareAndSet(false, true)) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("A Moonbase config reload is already running"));
        }
        try {
            AppConfig config = new ConfigLoader().load(dataDirectory);
            ConfigAuthority.encode(config, "");
            ChannelRegistry replacementChannels = new ChannelRegistry(config.channelDefinitions());
            ChatRouter replacementRouter = new ChatRouter(
                    replacementChannels, access, states, config.policy(), Clock.systemUTC(),
                    Permissions.BYPASS_CHANNEL_RESTRICTIONS);
            List<String> restartRequired = infrastructure.changed(config);

            commandRegistrar.register(
                    proxy, replacementChannels, states, repository, chat, access,
                    networkMessages, spies, responses, mail, config, this::reloadConfig);
            access.reconfigure(config.libertyBans.failClosed);
            itemLinks.reconfigure(config.itemLinks);
            coordinates.reconfigure(config.coordinates);
            placeholders.reconfigure(config.externalPlaceholders);
            delivery.reconfigure(
                    replacementChannels, config.formats, config.notifications, config.mentions,
                    config.itemLinks, config.coordinates, config.chat.clearLines,
                    java.time.Duration.ofMillis(config.chat.maxDeliveryAgeMillis));
            mentionCompletions.reconfigure(config.mentions);
            chat.reconfigure(
                    replacementRouter,
                    config.chat.maxPendingMessagesPerSender,
                    java.time.Duration.ofMillis(config.chat.maxMessageAgeMillis));
            channels = replacementChannels;
            responses.reconfigure(config.formats.responsePrefix, config.messages);
            networkActivity.reconfigure(config);
            if (commandRestrictions != null) {
                commandRestrictions.reconfigure(config.commandRestrictions.settings());
            }
            mail.reconfigure(config.utilities.settings());
            announcements.reconfigure(config.announcements.settings());
            if (configAuthority != null) {
                configAuthority.update(config);
                networkUtilities.reconfigure(config);
            }

            states.configurePreferences(config.utilities.settings().preferencesOff(), id -> {
                if (networkUtilities != null) {
                    networkUtilities.syncPreferences(id);
                }
            });
            discord.messaging(new DiscordMessages(access::linkedSender, chat, mail,
                    config.commandRestrictions.settings()));
            discord.configure(config.discord);
            CompletionStage<Void> repairs = states.reconfigure(
                    replacementChannels, config.defaultChannel);
            configureChatWarningSuppression(config.chat.suppressUnsecuredChatWarning);
            ConfigReloadResult result = new ConfigReloadResult(restartRequired);
            return repairs.handle((ignored, repairError) -> {
                if (repairError != null) {
                    logger.error("Moonbase reloaded, but some active channels could not be repaired", repairError);
                }
                logger.info("Moonbase config reloaded with {} channels{}",
                        replacementChannels.all().size(),
                        restartRequired.isEmpty()
                                ? ""
                                : "; restart required for " + String.join(", ", restartRequired));
                return result;
            }).whenComplete((ignored, error) -> reloading.set(false));
        } catch (Exception error) {
            reloading.set(false);
            logger.error("Moonbase config reload failed; the previous config remains active", error);
            return CompletableFuture.failedFuture(error);
        }
    }

    private SocialRepository createRepository(AppConfig config) throws Exception {
        if (!config.mariadb.enabled) {
            return new FileSocialRepository(dataDirectory.resolve("social-state.json"), config.defaultChannel, logger);
        }
        try {
            return new MariaDbSocialRepository(config.mariadb, config.defaultChannel);
        } catch (Exception error) {
            if (!config.mariadb.fallbackToMemory) {
                throw error;
            }
            logger.error("MariaDB is unavailable; using volatile in-memory storage as configured.", error);
            return new InMemorySocialRepository(config.defaultChannel);
        }
    }

    /**
     * Keeps playtime and last-seen records with the social data: in MariaDB when it is in use, so every proxy shares
     * them, and in this proxy's data directory otherwise.
     */
    private ActivityStore createActivityStore(AppConfig config) throws Exception {
        if (repository instanceof MariaDbSocialRepository mariadb) {
            return new MariaDbActivityStore(mariadb.dataSource(), config.mariadb, Clock.systemUTC(), logger);
        }
        return new FileActivityStore(new PlayerActivity(dataDirectory.resolve("player-activity.properties"),
                Clock.systemUTC()));
    }

    /** Keeps offline mail with the social data, like {@link #createActivityStore}. */
    private MailStore createMailStore(AppConfig config) throws Exception {
        if (repository instanceof MariaDbSocialRepository mariadb) {
            return new MariaDbMailStore(mariadb.dataSource(), config.mariadb, Clock.systemUTC());
        }
        return new FileMailStore(dataDirectory.resolve("mail.properties"), Clock.systemUTC(),
                java.util.concurrent.Executors.newSingleThreadExecutor(
                        Thread.ofPlatform().name("moonbase-mail").daemon().factory()));
    }

    private TeleportPreferenceStore createTeleportPreferences(AppConfig config) throws Exception {
        if (repository instanceof MariaDbSocialRepository mariadb) {
            return new MariaDbTeleportPreferenceStore(mariadb.dataSource(), config.mariadb, logger);
        }
        return new FileTeleportPreferenceStore(new TeleportPreferences(
                dataDirectory.resolve("teleport-preferences.properties")));
    }

    private MessageTransport createTransport(AppConfig config) {
        if (!config.rabbitmq.enabled) {
            logger.warn("RabbitMQ is disabled; chat is limited to this Velocity process.");
            return new LocalMessageTransport();
        }
        RabbitMessageTransport rabbit = new RabbitMessageTransport(config.rabbitmq, config.instanceId, executor);
        if (!config.rabbitmq.fallbackToLocal) {
            return rabbit;
        }
        return new FallbackMessageTransport(rabbit, logger);
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        cleanupRuntime();
    }

    private void cleanupRuntime() {
        ready = false;
        if (discord != null) {
            discord.close();
            discord = null;
        }
        if (globalChatFlush != null) {
            globalChatFlush.cancel();
            globalChatFlush = null;
        }
        if (voiceRefresh != null) {
            voiceRefresh.cancel();
            voiceRefresh = null;
        }
        if (voice != null) {
            voice.close();
            voice = null;
        }
        if (mentionFlush != null) {
            mentionFlush.cancel();
            mentionFlush = null;
        }
        if (configAuthority != null) {
            configAuthority.close();
            configAuthority = null;
        }
        if (unregisterAfk != null) {
            unregisterAfk.run();
            unregisterAfk = null;
        }
        if (unregisterTab != null) {
            unregisterTab.run();
            unregisterTab = null;
        }
        if (unregisterPlasmoVoice != null) {
            unregisterPlasmoVoice.run();
            unregisterPlasmoVoice = null;
        }
        if (unregisterChatWarningSuppression != null) {
            unregisterChatWarningSuppression.run();
            unregisterChatWarningSuppression = null;
        }
        if (networkUtilities != null) {
            networkUtilities.close();
            networkUtilities = null;
        }
        if (networkActivity != null) {
            networkActivity.close();
            networkActivity = null;
        }
        commandRestrictions = null;
        if (activityStore != null) {
            try {
                activityStore.close();
            } catch (Exception error) {
                logger.warn("Could not save Moonbase player activity", error);
            }
            activityStore = null;
        }
        if (mail != null) {
            mail.close();
            mail = null;
        }
        if (announcements != null) {
            announcements.close();
            announcements = null;
        }
        reloading.set(false);
        for (Object listener : List.copyOf(registeredRuntimeListeners)) {
            try {
                proxy.getEventManager().unregisterListener(this, listener);
            } catch (RuntimeException error) {
                logger.warn("Could not unregister a Moonbase runtime listener", error);
            }
        }
        registeredRuntimeListeners.clear();
        if (commandRegistrar != null) {
            try {
                commandRegistrar.unregister();
            } catch (RuntimeException error) {
                logger.warn("Could not unregister Moonbase commands", error);
            }
            commandRegistrar = null;
        }
        if (transport != null) {
            try {
                transport.close();
            } catch (RuntimeException error) {
                logger.warn("Could not close the Moonbase transport", error);
            }
            transport = null;
        }
        if (itemLinks != null) {
            try {
                itemLinks.close();
            } catch (RuntimeException error) {
                logger.warn("Could not close the Moonbase item-link bridge", error);
            }
            itemLinks = null;
        }
        if (coordinates != null) {
            try {
                coordinates.close();
            } catch (RuntimeException error) {
                logger.warn("Could not close the Moonbase coordinate bridge", error);
            }
            coordinates = null;
        }
        if (placeholders != null) {
            placeholders.close();
            placeholders = null;
        }
        if (repository != null) {
            try {
                repository.close();
            } catch (RuntimeException error) {
                logger.warn("Could not close Moonbase storage", error);
            }
            repository = null;
        }
        responses = null;
    }
}

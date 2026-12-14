package us.crafties.allinone;

import us.crafties.allinone.command.ModerationCommands;
import us.crafties.allinone.command.RankCommands;
import us.crafties.allinone.command.StreamerCommands;
import us.crafties.allinone.command.TeleportCommands;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AllinoneMod implements ModInitializer {
    public static final String MOD_ID = "allinone";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static Path dir;
    private static Config config;
    private static Database database;
    private static RankManager ranks;
    private static TeleportData teleports;
    private static StreamerMode streamer;
    private static ModerationManager moderation;
    private static volatile MinecraftServer server;

    @Override
    public void onInitialize() {
        dir = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);

        // Data is opened per server start and closed on stop, so singleplayer
        // worlds can be left and re-entered without restarting the game.
        ServerLifecycleEvents.SERVER_STARTING.register(AllinoneMod::start);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> stop());

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            TeleportCommands.register(dispatcher);
            StreamerCommands.register(dispatcher);
            ModerationCommands.register(dispatcher);
            RankCommands.register(dispatcher);
        });

        ChatHandler.register();

        // Purge expired teleport requests and cooldowns once a second.
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (s.getTickCount() % 20 == 0) {
                TeleportCommands.cleanup();
            }
        });

        // Remember where players died so /back can return them there. A fall into the void is not
        // a safe destination, so keep the previous location instead.
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player && teleports != null) {
                if (player.getY() >= Compat.level(player).dimensionType().minY()) {
                    teleports.setBack(player.getUUID(), Loc.of(player));
                }
            }
        });

        LOGGER.info("Allinone loaded.");
    }

    private static void start(MinecraftServer s) {
        List<String> failures = new ArrayList<>();
        try {
            config = Config.load(dir, failures);
            Lang.load(dir, config, failures);
            database = Database.open(dir.resolve("data.db"));
            ranks = new RankManager(dir, database);
            teleports = new TeleportData(database);
            streamer = new StreamerMode(database);
            moderation = new ModerationManager(database);
        } catch (Exception e) {
            // Refuse to run without storage rather than silently losing homes and punishments.
            throw new IllegalStateException("Allinone could not open its database at " + dir.resolve("data.db"), e);
        }
        server = s;
        if (!failures.isEmpty()) {
            LOGGER.warn("Allinone started with default or previous settings for: {}", String.join(", ", failures));
        }
        ChatHandler.refreshTeams();
    }

    private static void stop() {
        if (server != null) {
            ChatHandler.clearTeams();
        }
        server = null;
        TeleportCommands.reset();
        config = null;
        ranks = null;
        teleports = null;
        streamer = null;
        moderation = null;
        if (database != null) {
            database.close();
            database = null;
        }
    }

    /**
     * Re-reads config.json, the locale file and ranks.json from disk.
     *
     * @return the names of files that were broken and therefore not applied
     */
    public static List<String> reload() {
        List<String> failures = new ArrayList<>();
        Config previous = config;
        config = Config.load(dir, failures);
        if (failures.contains("config.json") && previous != null) {
            config = previous; // keep the working settings instead of reverting to defaults
        }
        Lang.load(dir, config, failures);
        if (ranks != null) {
            ranks.reload(failures);
        }
        ChatHandler.refreshTeams();
        return failures;
    }

    public static Path dir() { return dir; }
    /** Applies settings that were already validated and saved by an editor import. */
    public static void applyConfig(Config imported) {
        config = imported;
        Lang.load(dir, config, new ArrayList<>());
        ChatHandler.refreshTeams();
    }
    public static Config config() { return config; }
    public static RankManager ranks() { return ranks; }
    public static TeleportData teleports() { return teleports; }
    public static StreamerMode streamer() { return streamer; }
    public static ModerationManager moderation() { return moderation; }
    public static MinecraftServer server() { return server; }
}

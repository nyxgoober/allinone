package us.crafties.allinone.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import us.crafties.allinone.AllinoneMod;
import us.crafties.allinone.Compat;
import us.crafties.allinone.Lang;
import us.crafties.allinone.Loc;
import us.crafties.allinone.TeleportData;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

public final class TeleportCommands {
    private record Request(UUID from, boolean here, long expires) {}

    private static final Map<UUID, Request> REQUESTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> COOLDOWNS = new ConcurrentHashMap<>();

    private static final SuggestionProvider<CommandSourceStack> HOME_NAMES = (ctx, builder) -> {
        ServerPlayer player = ctx.getSource().getPlayer();
        List<String> names = player == null
                ? List.of()
                : List.copyOf(AllinoneMod.teleports().homes(player.getUUID()).keySet());
        return SharedSuggestionProvider.suggest(names, builder);
    };

    private static final SuggestionProvider<CommandSourceStack> WARP_NAMES =
            (ctx, builder) -> SharedSuggestionProvider.suggest(AllinoneMod.teleports().warpNames(), builder);

    private static final SuggestionProvider<CommandSourceStack> KNOWN_PLAYERS =
            (ctx, builder) -> SharedSuggestionProvider.suggest(AllinoneMod.teleports().knownNames(), builder);

    private TeleportCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        // ---- homes (each action has its own node; the old "home" node still grants all four) ----
        d.register(Commands.literal("sethome").requires(Cmd.perm("sethome", "home.set"))
                .executes(c -> setHome(c.getSource(), "home"))
                .then(Commands.argument("name", StringArgumentType.word())
                        .executes(c -> setHome(c.getSource(), StringArgumentType.getString(c, "name")))));

        // The root stays usable when the player has either node; the two branches then check their own.
        d.register(Commands.literal("home").requires(src -> Cmd.enabled("home")
                        && (AllinoneMod.ranks().has(src, "home.use")
                        || AllinoneMod.ranks().has(src, "home.others.tp")))
                .executes(c -> home(c.getSource(), null))
                .then(Commands.argument("name", StringArgumentType.word()).suggests(HOME_NAMES)
                        .executes(c -> home(c.getSource(), StringArgumentType.getString(c, "name")))
                        // /home <name> <player> only needs home.others.tp, not home.use.
                        .then(Commands.argument("player", StringArgumentType.greedyString()).suggests(KNOWN_PLAYERS)
                                .requires(Cmd.perm("home", "home.others.tp"))
                                .executes(c -> homeOf(c.getSource(),
                                        StringArgumentType.getString(c, "name"),
                                        StringArgumentType.getString(c, "player"))))));

        d.register(Commands.literal("delhome").requires(Cmd.perm("delhome", "home.delete"))
                .then(Commands.argument("name", StringArgumentType.word()).suggests(HOME_NAMES)
                        .executes(c -> delHome(c.getSource(), StringArgumentType.getString(c, "name")))));

        d.register(Commands.literal("homes").requires(src -> Cmd.enabled("homes")
                        && (AllinoneMod.ranks().has(src, "home.list")
                        || AllinoneMod.ranks().has(src, "home.others")))
                .executes(c -> listHomes(c.getSource()))
                // /homes <player> only needs home.others, not home.list.
                .then(Commands.argument("player", StringArgumentType.greedyString()).suggests(KNOWN_PLAYERS)
                        .requires(Cmd.perm("homes", "home.others"))
                        .executes(c -> listHomesOf(c.getSource(), StringArgumentType.getString(c, "player")))));

        // ---- warps ----
        d.register(Commands.literal("warp").requires(Cmd.perm("warp", "warp"))
                .then(Commands.argument("name", StringArgumentType.word()).suggests(WARP_NAMES)
                        .executes(c -> warp(c.getSource(), StringArgumentType.getString(c, "name")))));

        d.register(Commands.literal("warps").requires(Cmd.perm("warps", "warp"))
                .executes(c -> listWarps(c.getSource())));

        d.register(Commands.literal("setwarp").requires(Cmd.perm("setwarp", "warp.manage"))
                .then(Commands.argument("name", StringArgumentType.word())
                        .executes(c -> setWarp(c.getSource(), StringArgumentType.getString(c, "name")))));

        d.register(Commands.literal("delwarp").requires(Cmd.perm("delwarp", "warp.manage"))
                .then(Commands.argument("name", StringArgumentType.word()).suggests(WARP_NAMES)
                        .executes(c -> delWarp(c.getSource(), StringArgumentType.getString(c, "name")))));

        // ---- player to player ----
        d.register(Commands.literal("tpa").requires(Cmd.perm("tpa", "tpa"))
                .then(Commands.argument("player", EntityArgument.player())
                        .executes(c -> request(c.getSource(), EntityArgument.getPlayer(c, "player"), false))));

        d.register(Commands.literal("tpahere").requires(Cmd.perm("tpahere", "tpa"))
                .then(Commands.argument("player", EntityArgument.player())
                        .executes(c -> request(c.getSource(), EntityArgument.getPlayer(c, "player"), true))));

        d.register(Commands.literal("tpaccept").requires(Cmd.perm("tpa", "tpa", "tpaccept"))
                .executes(c -> accept(c.getSource())));

        d.register(Commands.literal("tpadeny").requires(Cmd.perm("tpa", "tpa", "tpadeny"))
                .executes(c -> deny(c.getSource())));

        d.register(Commands.literal("back").requires(Cmd.perm("back", "back"))
                .executes(c -> back(c.getSource())));
    }

    // ------------------------------------------------------------------ homes

    private static int setHome(CommandSourceStack src, String raw) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        String name = Cmd.clean(raw);
        if (name == null) return Msg.fail(src, "name.invalid");
        TeleportData data = AllinoneMod.teleports();
        Map<String, Loc> homes = data.homes(player.getUUID());
        int max = AllinoneMod.ranks().maxHomes(player.getUUID());
        boolean unlimited = AllinoneMod.ranks().has(player.getUUID(), "home.unlimited");
        if (!homes.containsKey(name) && homes.size() >= max && !unlimited) {
            return Msg.fail(src, "home.limit", "max", max);
        }
        data.setHome(player.getUUID(), name, Loc.of(player));
        return Msg.ok(src, "home.set", "name", name);
    }

    private static int home(CommandSourceStack src, String raw) throws CommandSyntaxException {
        if (!AllinoneMod.ranks().has(src, "home.use")) return Msg.fail(src, "error.no_permission");
        ServerPlayer player = src.getPlayerOrException();
        Map<String, Loc> homes = AllinoneMod.teleports().homes(player.getUUID());
        if (homes.isEmpty()) return Msg.fail(src, "home.none_yet");
        String name;
        if (raw != null) {
            name = Cmd.clean(raw);
        } else if (homes.containsKey("home")) {
            name = "home";
        } else if (homes.size() == 1) {
            name = homes.keySet().iterator().next();
        } else {
            return Msg.fail(src, "home.which", "list", String.join(", ", new TreeMap<>(homes).keySet()));
        }
        Loc loc = name == null ? null : homes.get(name);
        if (loc == null) return Msg.fail(src, "home.not_found", "name", raw);
        if (onCooldown(src, player)) return 0;
        if (!teleport(src, player, loc)) return 0;
        return Msg.ok(src, "home.teleported", "name", name);
    }

    private static int delHome(CommandSourceStack src, String raw) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        String name = Cmd.clean(raw);
        if (name == null || !AllinoneMod.teleports().deleteHome(player.getUUID(), name)) {
            return Msg.fail(src, "home.not_found", "name", raw);
        }
        return Msg.ok(src, "home.deleted", "name", name);
    }

    private static int listHomes(CommandSourceStack src) throws CommandSyntaxException {
        if (!AllinoneMod.ranks().has(src, "home.list")) return Msg.fail(src, "error.no_permission");
        ServerPlayer player = src.getPlayerOrException();
        Map<String, Loc> homes = AllinoneMod.teleports().homes(player.getUUID());
        if (homes.isEmpty()) return Msg.ok(src, "home.list_empty");
        int max = AllinoneMod.ranks().maxHomes(player.getUUID());
        Msg.ok(src, "home.header", "count", homes.size(), "max", max);
        homeLines(src, homes, Cmd.streamer(src));
        return homes.size();
    }

    /** One line per home with its coordinates; streamer mode shows *** instead. */
    private static void homeLines(CommandSourceStack src, Map<String, Loc> homes, boolean hide) {
        String mask = Lang.raw("streamer.mask");
        for (Map.Entry<String, Loc> e : new TreeMap<>(homes).entrySet()) {
            Loc loc = e.getValue();
            Msg.line(src, "home.entry", "name", e.getKey(),
                    "coords", hide ? mask : loc.coords(),
                    "dim", hide ? mask : Compat.dimensionLabel(loc.dim));
        }
    }

    private static java.util.UUID findPlayer(CommandSourceStack src, String raw) {
        String name = raw.trim();
        if (name.startsWith("@")) name = name.substring(1);
        java.util.UUID id = AllinoneMod.teleports().uuidOf(name);
        if (id == null) {
            Msg.fail(src, "player.unknown", "player", name);
        }
        return id;
    }

    private static int listHomesOf(CommandSourceStack src, String rawPlayer) {
        java.util.UUID id = findPlayer(src, rawPlayer);
        if (id == null) return 0;
        String owner = AllinoneMod.teleports().nameOf(id);
        Map<String, Loc> homes = AllinoneMod.teleports().homes(id);
        if (homes.isEmpty()) return Msg.ok(src, "home.list_empty_other", "player", owner);
        Msg.ok(src, "home.header_other", "player", owner, "count", homes.size());
        // The owner's streamer setting wins: a moderator must not reveal a streamer's base.
        boolean hide = Cmd.streamer(src) || AllinoneMod.streamer().isOn(id);
        homeLines(src, homes, hide);
        return homes.size();
    }

    private static int homeOf(CommandSourceStack src, String raw, String rawPlayer) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        java.util.UUID id = findPlayer(src, rawPlayer);
        if (id == null) return 0;
        String owner = AllinoneMod.teleports().nameOf(id);
        String name = Cmd.clean(raw);
        Loc loc = name == null ? null : AllinoneMod.teleports().homes(id).get(name);
        if (loc == null) return Msg.fail(src, "home.not_found_other", "player", owner, "name", raw);
        if (onCooldown(src, player)) return 0;
        if (!teleport(src, player, loc)) return 0;
        return Msg.ok(src, "home.teleported_other", "player", owner, "name", name);
    }

    // ------------------------------------------------------------------ warps

    private static int warp(CommandSourceStack src, String raw) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        String name = Cmd.clean(raw);
        Loc loc = name == null ? null : AllinoneMod.teleports().warp(name);
        if (loc == null) return Msg.fail(src, "warp.not_found", "name", raw);
        if (onCooldown(src, player)) return 0;
        if (!teleport(src, player, loc)) return 0;
        return Msg.ok(src, "warp.teleported", "name", name);
    }

    private static int listWarps(CommandSourceStack src) {
        List<String> names = AllinoneMod.teleports().warpNames();
        return names.isEmpty() ? Msg.ok(src, "warp.none") : Msg.ok(src, "warp.list", "list", String.join(", ", names));
    }

    private static int setWarp(CommandSourceStack src, String raw) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        String name = Cmd.clean(raw);
        if (name == null) return Msg.fail(src, "name.invalid");
        AllinoneMod.teleports().setWarp(name, Loc.of(player));
        return Msg.ok(src, "warp.set", "name", name);
    }

    private static int delWarp(CommandSourceStack src, String raw) {
        String name = Cmd.clean(raw);
        if (name == null || !AllinoneMod.teleports().deleteWarp(name)) {
            return Msg.fail(src, "warp.not_found", "name", raw);
        }
        return Msg.ok(src, "warp.deleted", "name", name);
    }

    // ------------------------------------------------------------------ tpa / back

    private static int request(CommandSourceStack src, ServerPlayer target, boolean here) throws CommandSyntaxException {
        ServerPlayer me = src.getPlayerOrException();
        if (me.getUUID().equals(target.getUUID())) return Msg.fail(src, "tpa.self");
        long now = System.currentTimeMillis();
        cleanup();
        int limit = Math.max(1, AllinoneMod.config().maxTpaRequests);
        int pending = 0;
        for (Request r : REQUESTS.values()) {
            if (r.from().equals(me.getUUID()) && r.expires() > now) pending++;
        }
        if (pending >= limit) return Msg.fail(src, "tpa.too_many", "max", limit);
        long expires = now + AllinoneMod.config().tpaTimeoutSeconds * 1000L;
        REQUESTS.put(target.getUUID(), new Request(me.getUUID(), here, expires));
        Msg.tell(target, ChatFormatting.YELLOW, here ? "tpa.incoming_here" : "tpa.incoming",
                "player", Compat.name(me));
        return Msg.ok(src, "tpa.sent", "player", Compat.name(target));
    }

    private static int accept(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer me = src.getPlayerOrException();
        Request r = REQUESTS.remove(me.getUUID());
        if (r == null || r.expires() < System.currentTimeMillis()) return Msg.fail(src, "tpa.none_pending");
        ServerPlayer from = src.getServer().getPlayerList().getPlayer(r.from());
        if (from == null) return Msg.fail(src, "tpa.offline");
        ServerPlayer mover = r.here() ? me : from;
        ServerPlayer destination = r.here() ? from : me;
        // The cooldown belongs to the mover, not necessarily to the player who accepted.
        if (onCooldown(src, mover)) return 0;
        if (!teleport(src, mover, Loc.of(destination))) return 0;
        Msg.tell(from, ChatFormatting.GREEN, "tpa.accepted_notice", "player", Compat.name(me));
        return Msg.ok(src, "tpa.accepted");
    }

    private static int deny(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer me = src.getPlayerOrException();
        Request r = REQUESTS.remove(me.getUUID());
        if (r == null || r.expires() < System.currentTimeMillis()) return Msg.fail(src, "tpa.none_pending");
        ServerPlayer from = src.getServer().getPlayerList().getPlayer(r.from());
        if (from != null) Msg.tell(from, ChatFormatting.RED, "tpa.denied_notice", "player", Compat.name(me));
        return Msg.ok(src, "tpa.denied");
    }

    private static int back(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        Loc loc = AllinoneMod.teleports().back(player.getUUID());
        if (loc == null) return Msg.fail(src, "back.none");
        if (onCooldown(src, player)) return 0;
        if (!teleport(src, player, loc)) return 0;
        return Msg.ok(src, "back.done");
    }

    /** Called from the server tick; removes expired requests and stale cooldown timestamps. */
    public static void cleanup() {
        long now = System.currentTimeMillis();
        REQUESTS.values().removeIf(r -> r.expires() <= now);
        COOLDOWNS.values().removeIf(expiry -> expiry <= now);
    }

    public static void reset() {
        REQUESTS.clear();
        COOLDOWNS.clear();
    }

    // ------------------------------------------------------------------ helpers

    private static boolean onCooldown(CommandSourceStack src, ServerPlayer who) {
        int cooldown = AllinoneMod.config().teleportCooldownSeconds;
        if (cooldown <= 0 || AllinoneMod.ranks().has(who.getUUID(), "tp.bypass")) return false;
        long left = COOLDOWNS.getOrDefault(who.getUUID(), 0L) - System.currentTimeMillis();
        if (left <= 0) return false;
        long seconds = (left + 999) / 1000;
        if (src.getEntity() == who) {
            Msg.fail(src, "teleport.cooldown", "seconds", seconds);
        } else {
            Msg.tell(who, ChatFormatting.RED, "teleport.cooldown", "seconds", seconds);
        }
        return true;
    }

    /** Teleports {@code who} to {@code dest}, remembering where they came from for /back. */
    private static boolean teleport(CommandSourceStack src, ServerPlayer who, Loc dest) {
        ServerLevel level = Compat.findLevel(src.getServer(), dest.dim);
        if (level == null) {
            Msg.fail(src, "teleport.dimension_missing");
            return false;
        }
        Loc safe = Compat.findSafe(level, dest);
        if (safe == null) {
            Msg.fail(src, "teleport.unsafe");
            return false;
        }
        if (who.getVehicle() != null) who.removeVehicle();
        who.ejectPassengers();
        AllinoneMod.teleports().setBack(who.getUUID(), Loc.of(who));
        Compat.teleport(who, level, safe.x, safe.y, safe.z, safe.yaw, safe.pitch);
        COOLDOWNS.put(who.getUUID(),
                System.currentTimeMillis() + AllinoneMod.config().teleportCooldownSeconds * 1000L);
        return true;
    }
}

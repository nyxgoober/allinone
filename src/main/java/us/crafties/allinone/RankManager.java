package us.crafties.allinone;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;

public final class RankManager {
    public static final class Rank {
        public String prefix = "";
        public String color = "white";
        public int maxHomes = 2;
        public String inherits = null;
        public List<String> permissions = new ArrayList<>();
    }

    /** Rank definitions; package-visible so the editor bundle can validate before writing. */
    static final class Data {
        String defaultRank = "default";
        Map<String, Rank> ranks = new LinkedHashMap<>();
    }
    private final Path file;
    private final Database db;
    private final Map<String, String> players = new HashMap<>();
    private Data data;

    /** Rank definitions live in ranks.json (hand-edited); who has which rank lives in the database. */
    public RankManager(Path dir, Database db) throws SQLException {
        this.file = dir.resolve("ranks.json");
        this.db = db;
        this.data = load(new ArrayList<>());
        db.eachSafe("SELECT uuid, rank_name FROM player_ranks", rs -> {
            String id = rs.getString(1);
            if (isUuid(id)) {
                players.put(id, rs.getString(2));
            }
        });
    }

    private static boolean isUuid(String value) {
        if (value == null) return false;
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private Data load(List<String> failures) {
        JsonStore.Result<Data> result = JsonStore.loadAndCompleteResult(file, Data.class, RankManager::defaults, d -> d);
        if (result.broken()) {
            failures.add("ranks.json");
            return data != null ? data : defaults();
        }
        Data incoming = result.value();
        try {
            validate(incoming);
            return incoming;
        } catch (IllegalArgumentException e) {
            // A hand-edited file must never silently drop everyone to the default rank.
            JsonStore.backupBroken(file, e);
            failures.add("ranks.json");
            AllinoneMod.LOGGER.error("ranks.json is invalid and was not loaded; keeping the previous ranks", e);
            return data != null ? data : defaults();
        }
    }

    public void reload() {
        reload(new ArrayList<>());
    }

    public void reload(List<String> failures) {
        data = load(failures);
    }

    private static Rank rank(String prefix, String color, int maxHomes, String inherits, String... perms) {
        Rank r = new Rank();
        r.prefix = prefix;
        r.color = color;
        r.maxHomes = maxHomes;
        r.inherits = inherits;
        r.permissions = new ArrayList<>(Arrays.asList(perms));
        return r;
    }

    private static Data defaults() {
        Data d = new Data();
        d.ranks.put("default", rank("", "gray", 2, null, "home", "warp", "tpa", "back"));
        d.ranks.put("vip", rank("VIP", "gold", 5, "default"));
        d.ranks.put("moderator", rank("Mod", "aqua", 8, "vip",
                "mod.mute", "mod.warn", "mod.tempban", "mod.exempt", "tp.bypass",
                "home.others", "home.others.tp"));
        d.ranks.put("admin", rank("Admin", "red", 20, "moderator", "*"));
        return d;
    }

    // ---- web editor support ----

    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern PERM = Pattern.compile("-?[a-z0-9_.*-]{1,64}");

    /** The rank definitions as JSON (player assignments are not included). */
    public String exportJson() {
        return JsonStore.toJson(data);
    }

    /**
     * Replaces the rank definitions with the ones in an editor code.
     * The previous ranks.json is kept as ranks.json.bak.
     *
     * @return how many ranks were imported
     * @throws IllegalArgumentException with a readable message if the code is invalid
     */
    public int importCode(String code) {
        return importJson(EditorCodec.decode(code));
    }

    /**
     * Replaces the rank definitions with the ones in {@code json}.
     * The previous ranks.json is kept as ranks.json.bak.
     *
     * @return how many ranks were imported
     * @throws IllegalArgumentException with a readable message if the JSON is invalid
     */
    public int importJson(String json) {
        Data incoming = parse(json);
        validate(incoming);
        return apply(incoming);
    }

    /** Parses rank definitions without applying them, keeping the file untouched. */
    static Data parse(String json) {
        try {
            return JsonStore.fromJson(json, Data.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(Lang.raw("error.ranks.invalid_data"));
        }
    }

    /** Validates parsed definitions without applying them (shared by load, reload and import). */
    static void check(Data data) {
        validate(data);
    }

    /** Writes already-validated rank definitions, keeping the previous file as ranks.json.bak. */
    int apply(Data incoming) {
        try {
            if (Files.exists(file)) {
                Files.copy(file, file.resolveSibling("ranks.json.bak"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(Lang.raw("error.ranks.backup", "error", e.getMessage()));
        }
        data = incoming;
        JsonStore.save(file, data);
        return data.ranks.size();
    }

    /** Also called on load and reload, so hand-edited files are checked just like imported ones. */
    private static void validate(Data d) {
        if (d == null || d.ranks == null || d.ranks.isEmpty()) {
            throw new IllegalArgumentException(Lang.raw("error.ranks.empty"));
        }
        if (d.defaultRank == null || !d.ranks.containsKey(d.defaultRank)) {
            throw new IllegalArgumentException(Lang.raw("error.ranks.no_default"));
        }
        for (Map.Entry<String, Rank> entry : d.ranks.entrySet()) {
            String name = entry.getKey();
            Rank r = entry.getValue();
            if (!NAME.matcher(name).matches() || r == null) {
                throw new IllegalArgumentException(Lang.raw("error.ranks.bad_name", "rank", name));
            }
            if (r.prefix == null) r.prefix = "";
            if (r.prefix.length() > 16) {
                throw new IllegalArgumentException(Lang.raw("error.ranks.prefix_long", "rank", name));
            }
            ChatFormatting color = Compat.color(r.color);
            if (color == null) {
                throw new IllegalArgumentException(Lang.raw("error.ranks.color", "rank", name, "color", r.color));
            }
            if (r.maxHomes < 0 || r.maxHomes > 1000) {
                throw new IllegalArgumentException(Lang.raw("error.ranks.max_homes", "rank", name));
            }
            if (r.permissions == null) r.permissions = new ArrayList<>();
            for (String p : r.permissions) {
                if (p == null || !PERM.matcher(p).matches()) {
                    throw new IllegalArgumentException(Lang.raw("error.ranks.permission", "rank", name, "permission", p));
                }
            }
            if (r.inherits != null && !d.ranks.containsKey(r.inherits)) {
                throw new IllegalArgumentException(Lang.raw("error.ranks.inherits", "rank", name, "parent", r.inherits));
            }
            Set<String> seen = new HashSet<>();
            seen.add(name);
            for (String c = r.inherits; c != null; c = d.ranks.get(c).inherits) {
                if (!seen.add(c)) {
                    throw new IllegalArgumentException(Lang.raw("error.ranks.loop", "rank", name));
                }
            }
        }
    }

    public String rankName(UUID id) {
        String name = id == null ? null : players.get(id.toString());
        return (name != null && data.ranks.containsKey(name)) ? name : data.defaultRank;
    }

    public Rank rank(UUID id) {
        Rank r = data.ranks.get(rankName(id));
        return r != null ? r : new Rank();
    }

    public boolean exists(String rankName) {
        return rankName != null && data.ranks.containsKey(rankName);
    }

    public Set<String> rankNames() {
        return data.ranks.keySet();
    }

    public void set(UUID id, String rankName) {
        players.put(id.toString(), rankName);
        db.update("INSERT OR REPLACE INTO player_ranks (uuid, rank_name) VALUES (?, ?)", id.toString(), rankName);
    }

    public int maxHomes(UUID id) {
        return Math.max(0, rank(id).maxHomes);
    }

    public boolean has(UUID id, String node) {
        if (id == null || node == null) return false;
        Config config = AllinoneMod.config();
        if (config != null && config.operatorsAreAdmins && isOp(id)) {
            return true;
        }
        return rankHas(rankName(id), node, new HashSet<>());
    }

    /**
     * Console and command blocks (no executing entity) are trusted server-side sources. An arbitrary
     * entity from {@code /execute as <mob>} is not: it must not inherit operator permissions.
     */
    public boolean has(CommandSourceStack src, String node) {
        Entity entity = src.getEntity();
        if (entity instanceof ServerPlayer player) {
            return has(player.getUUID(), node);
        }
        return entity == null;
    }

    /** True when the vanilla operator list gives this UUID admin rights (and the setting is on). */
    public boolean isOp(UUID id) {
        Config config = AllinoneMod.config();
        MinecraftServer server = AllinoneMod.server();
        if (config == null || !config.operatorsAreAdmins || server == null || id == null) {
            return false;
        }
        PlayerList list = server.getPlayerList();
        ServerPlayer online = list.getPlayer(id);
        try {
            NameAndId user = online != null ? online.nameAndId() : new NameAndId(id, "");
            return list.isOp(user);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Negative nodes (prefixed with "-") win over grants, including inherited ones. */
    private boolean rankHas(String rankName, String node, Set<String> seen) {
        Rank r = data.ranks.get(rankName);
        if (r == null || !seen.add(rankName)) {
            return false;
        }
        List<String> perms = r.permissions == null ? List.of() : r.permissions;
        for (String granted : perms) {
            if (granted != null && granted.startsWith("-") && matches(granted.substring(1), node)) {
                return false;
            }
        }
        boolean granted = false;
        for (String perm : perms) {
            if (perm != null && !perm.startsWith("-") && matches(perm, node)) {
                granted = true;
            }
        }
        if (r.inherits != null && rankHas(r.inherits, node, seen)) {
            granted = true;
        }
        return granted;
    }

    private static boolean matches(String granted, String node) {
        if (granted.equals("*") || granted.equals(node)) {
            return true;
        }
        // The legacy "home" node still grants the four player-owned home commands, but not home.others.
        if (granted.equals("home") && (node.equals("home.set") || node.equals("home.delete")
                || node.equals("home.list") || node.equals("home.use"))) {
            return true;
        }
        return granted.endsWith(".*") && node.startsWith(granted.substring(0, granted.length() - 1));
    }

    public Component prefix(UUID id) {
        Rank r = rank(id);
        if (r.prefix == null || r.prefix.isBlank()) {
            return Component.empty();
        }
        MutableComponent text = Component.literal(Lang.raw("chat.rank_format", "prefix", r.prefix));
        ChatFormatting color = Compat.color(r.color);
        return color != null ? text.withStyle(color) : text;
    }
}

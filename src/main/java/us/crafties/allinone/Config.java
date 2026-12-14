package us.crafties.allinone;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class Config {
    /** How long a /tpa request stays valid, in seconds. */
    public int tpaTimeoutSeconds = 60;
    /** Minimum time between teleports per player (0 disables). */
    public int teleportCooldownSeconds = 3;
    /** Maximum number of pending /tpa requests one player may have. */
    public int maxTpaRequests = 3;
    /**
     * Treat vanilla operators as having every plugin permission. Enabled by default; set to false to
     * require an explicit rank (useful when ops are given to trusted players who should not moderate).
     */
    public boolean operatorsAreAdmins = true;
    /** Web editor page shown by /allinone editor (leave empty to hide; the code is always saved locally). */
    public String editorUrl = "";
    /** Language file to use: config/allinone/locales/<locale>.json (e.g. "en"). */
    public String locale = "en";
    /**
     * Commands to turn off, by name without the slash, e.g. ["tpa", "tpahere", "warn"].
     * They disappear from tab-complete and cannot be run. "allinone" cannot be disabled.
     */
    public List<String> disabledCommands = new ArrayList<>();
    /** White-labeling: how the plugin introduces its own output. */
    public Branding branding = new Branding();

    /** Every command name that may appear in disabledCommands. */
    public static final Set<String> KNOWN_COMMANDS = Set.copyOf(new LinkedHashSet<>(List.of(
            "sethome", "home", "delhome", "homes", "warp", "warps", "setwarp", "delwarp",
            "tpa", "tpahere", "tpaccept", "tpadeny", "back", "streamer",
            "mute", "unmute", "warn", "warnings", "tempban", "untempban", "banip", "unbanip",
            "rank", "allinone")));

    public static final class Branding {
        /** Put the prefix in front of every message the plugin sends. */
        public boolean enabled = true;
        /** Your server name. Also available as {server} in locale files. */
        public String name = "Allinone";
        /** Shape of the prefix; {name} is replaced by "name". Supports &-color codes. */
        public String format = "[{name}]";
        /** Color of the prefix when format has no &-codes (any Minecraft color name). */
        public String color = "gold";
    }

    public boolean isDisabled(String command) {
        if (disabledCommands == null || command == null || command.equals("allinone")) {
            return false;
        }
        for (String name : disabledCommands) {
            if (name != null && name.replaceFirst("^/", "").trim().toLowerCase(Locale.ROOT).equals(command)) {
                return true;
            }
        }
        return false;
    }

    /** True when the command or any of its aliases is disabled (e.g. tpa/tpaccept). */
    public boolean isDisabled(String command, String[] aliases) {
        if (isDisabled(command)) return true;
        for (String alias : aliases) {
            if (alias != null && isDisabled(alias)) return true;
        }
        return false;
    }

    /**
     * Reads config.json. {@code failures} receives "config.json" when the file was unreadable, so the
     * reload command can tell the owner that the previous settings stayed in effect.
     */
    public static Config load(Path dir, List<String> failures) {
        JsonStore.Result<Config> result = JsonStore.loadAndCompleteResult(
                dir.resolve("config.json"), Config.class, Config::new, Config::normalize);
        if (result.broken()) {
            failures.add("config.json");
        }
        return result.value();
    }

    public static Config load(Path dir) {
        return load(dir, new ArrayList<>());
    }

    /** Parses and cleans settings from an editor code without touching the files on disk. */
    static Config parse(String json) {
        Config incoming;
        try {
            incoming = JsonStore.fromJson(json, Config.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(Lang.raw("error.config.invalid_data"));
        }
        if (incoming == null) {
            throw new IllegalArgumentException(Lang.raw("error.config.invalid_data"));
        }
        return normalize(incoming);
    }

    /** Rejects settings an editor import should not write; readable messages for the player. */
    static void check(Config c) {
        if (c.branding.color != null && Compat.color(c.branding.color) == null) {
            throw new IllegalArgumentException(Lang.raw("error.config.color", "color", c.branding.color));
        }
        for (String command : c.disabledCommands) {
            String clean = command == null ? "" : command.replaceFirst("^/", "").trim().toLowerCase(Locale.ROOT);
            if (!KNOWN_COMMANDS.contains(clean)) {
                throw new IllegalArgumentException(Lang.raw("error.config.command", "command", command));
            }
        }
    }

    /** Writes already-validated settings, keeping the previous file as config.json.bak. */
    static void apply(Path dir, Config c) {
        Path file = dir.resolve("config.json");
        try {
            if (Files.exists(file)) {
                Files.copy(file, file.resolveSibling("config.json.bak"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException(Lang.raw("error.config.backup", "error", e.getMessage()));
        }
        JsonStore.save(file, c);
    }

    private static Config normalize(Config c) {
        // Older config.json files lack the new fields; Gson leaves them null/0.
        if (c.branding == null) c.branding = new Branding();
        if (c.locale == null || !c.locale.matches("[A-Za-z0-9_-]{1,32}")) c.locale = "en";
        if (c.disabledCommands == null) c.disabledCommands = new ArrayList<>();
        c.tpaTimeoutSeconds = clamp(c.tpaTimeoutSeconds, 1, 86_400, 60);
        c.teleportCooldownSeconds = clamp(c.teleportCooldownSeconds, 0, 86_400, 3);
        c.maxTpaRequests = clamp(c.maxTpaRequests, 1, 20, 3);
        if (c.editorUrl == null || c.editorUrl.contains("claude.ai/artifact/")) c.editorUrl = "";
        if (c.branding.name == null || c.branding.name.isBlank()) c.branding.name = "Allinone";
        if (c.branding.format == null || c.branding.format.isBlank()) c.branding.format = "[{name}]";
        if (c.branding.color == null || c.branding.color.isBlank()) c.branding.color = "gold";
        for (String name : c.disabledCommands) {
            if (name == null) continue;
            String clean = name.replaceFirst("^/", "").trim().toLowerCase(Locale.ROOT);
            if (!clean.isEmpty() && !KNOWN_COMMANDS.contains(clean)) {
                AllinoneMod.LOGGER.warn("disabledCommands contains unknown command '{}'", name);
            }
        }
        return c;
    }

    private static int clamp(int value, int min, int max, int fallback) {
        if (value <= 0 && min > 0) return fallback;
        return Math.max(min, Math.min(max, value));
    }
}

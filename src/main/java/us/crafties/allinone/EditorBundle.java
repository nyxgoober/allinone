package us.crafties.allinone;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The web editor round-trip. New codes carry both the rank definitions and config.json:
 * {@code {"format":"allinone-editor","version":2,"ranks":{...},"config":{...}}}.
 * Older codes that contain only ranks are still accepted and still import.
 */
public final class EditorBundle {
    public static final String FORMAT = "allinone-editor";
    public static final int VERSION = 2;

    /** What the import command did, for its reply. */
    public record Result(int ranks, boolean config) {}

    private EditorBundle() {}

    /** Everything the editor page may change, as a single copy-pasteable code. */
    public static String exportCode() {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("version", VERSION);
        root.add("ranks", JsonParser.parseString(AllinoneMod.ranks().exportJson()));
        Config config = AllinoneMod.config();
        if (config != null) {
            root.add("config", JsonParser.parseString(JsonStore.toJson(config)));
        }
        return EditorCodec.encode(root.toString());
    }

    /**
     * Validates the whole code first and only then writes ranks.json and config.json, so a bad
     * code leaves both files untouched. Older ranks-only codes keep working.
     *
     * @throws IllegalArgumentException with a player-readable message if the code is invalid
     */
    public static Result importCode(String code) {
        JsonObject root = parseRoot(code);
        if (root.has("defaultRank") || !root.has("ranks")) {
            // Pre-2.0 code: the whole document is the ranks file.
            return new Result(AllinoneMod.ranks().importJson(root.toString()), false);
        }

        JsonElement ranksElement = root.get("ranks");
        if (ranksElement == null || !ranksElement.isJsonObject()) {
            throw new IllegalArgumentException(Lang.raw("error.ranks.invalid_data"));
        }
        RankManager.Data ranks = RankManager.parse(ranksElement.toString());
        RankManager.check(ranks);

        JsonElement configElement = root.get("config");
        Config config = null;
        if (configElement != null && configElement.isJsonObject()) {
            config = Config.parse(configElement.toString());
            Config.check(config);
        }

        int count = AllinoneMod.ranks().apply(ranks);
        if (config != null) {
            Config.apply(AllinoneMod.dir(), config);
            AllinoneMod.applyConfig(config);
        }
        return new Result(count, config != null);
    }

    private static JsonObject parseRoot(String code) {
        JsonElement decoded;
        try {
            decoded = JsonParser.parseString(EditorCodec.decode(code));
        } catch (IllegalArgumentException e) {
            throw e; // decode() already produced a readable message
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(Lang.raw("error.editor.damaged"));
        }
        if (!decoded.isJsonObject()) {
            throw new IllegalArgumentException(Lang.raw("error.ranks.invalid_data"));
        }
        return decoded.getAsJsonObject();
    }
}

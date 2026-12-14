package us.crafties.allinone;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Every player-facing message lives in config/allinone/locales/&lt;locale&gt;.json.
 * <ul>
 *   <li>{@code {placeholders}} are filled in by the code; {@code {server}} is always the branding name.
 *       Filled-in values (player names, reasons...) are inserted as plain text, never parsed for codes.</li>
 *   <li>{@code &a}, {@code &l}, {@code &r}... at the start of a word color the text like old section-sign codes.
 *       An & in the middle of a word (for example "Q&A") is literal text.</li>
 *   <li>Keys missing from a locale file are copied in from the bundled English file.</li>
 * </ul>
 */
public final class Lang {
    private static final String BUNDLED = "/assets/allinone/locales/en.json";
    private static final Type MAP = new TypeToken<LinkedHashMap<String, String>>() {}.getType();
    private static final Gson GSON = new Gson();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z_]+)\\}");
    private static final Pattern CODES = Pattern.compile("(?<!\\S)&[0-9a-fA-Fk-oK-OrR]");
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private static volatile Map<String, String> messages = Map.of();
    private static volatile Map<String, String> english = Map.of();
    private static volatile boolean lastLoadBroken = false;

    private Lang() {}

    // ------------------------------------------------------------------ loading

    public static void load(Path dir, Config config) {
        load(dir, config, new java.util.ArrayList<>());
    }

    /** {@code failures} receives "locale" when the locale file was unreadable. */
    public static void load(Path dir, Config config, List<String> failures) {
        Path folder = dir.resolve("locales");
        english = readBundled();
        WARNED.clear();
        lastLoadBroken = false;

        try {
            Files.createDirectories(folder);
            Path en = folder.resolve("en.json");
            if (!Files.exists(en)) {
                // First run: hand the server owner an editable copy of the defaults.
                try (InputStream in = Lang.class.getResourceAsStream(BUNDLED)) {
                    if (in != null) {
                        Files.write(en, in.readAllBytes());
                    }
                }
            }
        } catch (IOException e) {
            AllinoneMod.LOGGER.warn("Could not create the locales folder {}", folder, e);
        }

        String locale = config.locale != null && config.locale.matches("[A-Za-z0-9_-]{1,32}") ? config.locale : "en";
        Path file = folder.resolve(locale + ".json");
        if (!Files.exists(file)) {
            AllinoneMod.LOGGER.warn("Locale file {} does not exist, using English.", file);
            locale = "en";
            file = folder.resolve("en.json");
        }

        JsonStore.Result<Map<String, String>> result = JsonStore.loadResult(file, MAP, LinkedHashMap::new);
        Map<String, String> loaded = result.value();
        Map<String, String> merged = new LinkedHashMap<>(loaded);
        int added = 0;
        for (Map.Entry<String, String> e : english.entrySet()) {
            if (merged.putIfAbsent(e.getKey(), e.getValue()) == null) {
                added++;
            }
        }
        if (result.broken()) {
            // A broken locale file is kept as .broken; never replace it with English.
            lastLoadBroken = true;
            failures.add("locale");
            AllinoneMod.LOGGER.warn("Using the bundled English messages until {} is fixed.", file.getFileName());
        } else if (added > 0) {
            // Write the new keys into the file so the owner can see and translate them.
            AllinoneMod.LOGGER.info("Added {} missing message(s) to {}", added, file.getFileName());
            JsonStore.save(file, merged);
        }
        validatePlaceholders(merged);
        if (!result.broken()) {
            messages = merged;
        }
        // On a broken file we keep the messages already in memory (or the bundled English fallback).
    }

    public static boolean lastLoadBroken() {
        return lastLoadBroken;
    }

    /** Warns about placeholders that the code will never fill, e.g. a typo like {plyer}. */
    private static void validatePlaceholders(Map<String, String> merged) {
        for (Map.Entry<String, String> e : merged.entrySet()) {
            String template = english.get(e.getKey());
            if (template == null || !(e.getValue() instanceof String value)) {
                continue;
            }
            Set<String> known = placeholders(template);
            known.add("server");
            for (String found : placeholders(value)) {
                if (!known.contains(found)) {
                    AllinoneMod.LOGGER.warn("Locale key '{}' uses unknown placeholder '{{}}' (the code cannot fill it)",
                            e.getKey(), found);
                }
            }
        }
    }

    private static Set<String> placeholders(String text) {
        Set<String> out = new java.util.LinkedHashSet<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static Map<String, String> readBundled() {
        try (InputStream in = Lang.class.getResourceAsStream(BUNDLED)) {
            if (in == null) {
                AllinoneMod.LOGGER.error("Bundled locale {} is missing from the jar.", BUNDLED);
                return Map.of();
            }
            Map<String, String> m = GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), MAP);
            return m != null ? m : Map.of();
        } catch (IOException | RuntimeException e) {
            AllinoneMod.LOGGER.error("Could not read the bundled locale", e);
            return Map.of();
        }
    }

    // ------------------------------------------------------------------ text

    /** The raw template for a key (locale file, then bundled English, then the key itself). */
    private static String template(String key) {
        String text = messages.get(key);
        if (text == null) {
            text = english.get(key);
        }
        if (text == null) {
            if (WARNED.add(key)) {
                AllinoneMod.LOGGER.warn("Missing message key '{}'", key);
            }
            return key;
        }
        return text;
    }

    private static Map<String, String> values(Object[] kv) {
        Map<String, String> vals = new LinkedHashMap<>();
        vals.put("server", serverName());
        for (int i = 0; i + 1 < kv.length; i += 2) {
            vals.put(String.valueOf(kv[i]), String.valueOf(kv[i + 1]));
        }
        return vals;
    }

    /**
     * The message as a plain string with placeholders filled in and color codes removed.
     * kv is key, value, key, value...
     */
    public static String raw(String key, Object... kv) {
        String text = CODES.matcher(template(key)).replaceAll("");
        Map<String, String> vals = values(kv);
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String v = vals.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(v != null ? v : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** The message as chat text. {@code base} is the starting color (null = inherit). */
    public static Component text(String key, ChatFormatting base, Object... kv) {
        return render(template(key), base, values(kv));
    }

    /**
     * The message with the server's branding prefix in front (if branding is on). Every line of a
     * multi-line message gets its own prefix, not just the first one.
     */
    public static Component prefixed(String key, ChatFormatting base, Object... kv) {
        String text = template(key);
        if (!text.contains("\n")) {
            return Component.empty().append(prefix()).append(render(text, base, values(kv)));
        }
        MutableComponent root = Component.empty();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                root.append(Component.literal("\n"));
            }
            root.append(prefix()).append(render(lines[i], base, values(kv)));
        }
        return root;
    }

    // ------------------------------------------------------------------ branding

    public static String serverName() {
        Config c = AllinoneMod.config();
        return c == null || c.branding == null || c.branding.name == null ? "" : c.branding.name;
    }

    /** The white-label prefix, including a trailing space; empty when branding is off. */
    public static Component prefix() {
        Config c = AllinoneMod.config();
        if (c == null || c.branding == null || !c.branding.enabled) {
            return Component.empty();
        }
        Config.Branding b = c.branding;
        String format = b.format == null ? "" : b.format;
        String text = format.replace("{name}", b.name == null ? "" : b.name);
        if (text.isBlank()) {
            return Component.empty();
        }
        ChatFormatting color = Compat.color(b.color);
        if (color == null) {
            color = ChatFormatting.GOLD;
        }
        return Component.empty().append(render(text, color, Map.of())).append(Component.literal(" "));
    }

    // ------------------------------------------------------------------ &-code rendering

    private static final class Look {
        ChatFormatting color;
        boolean bold, italic, underline, strike, obfuscated;

        void clear(ChatFormatting base) {
            color = base;
            bold = italic = underline = strike = obfuscated = false;
        }
    }

    /**
     * Turns a template into a component: &amp;-codes at word boundaries style the template text, and
     * {@code {placeholders}} found in {@code vals} are inserted as plain, unparsed text.
     */
    private static Component render(String text, ChatFormatting base, Map<String, String> vals) {
        MutableComponent root = Component.empty();
        StringBuilder buf = new StringBuilder();
        Look st = new Look();
        st.clear(base);

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);

            if (ch == '{') {
                Matcher m = PLACEHOLDER.matcher(text).region(i, text.length());
                if (m.lookingAt() && vals.containsKey(m.group(1))) {
                    flush(root, buf, st);
                    buf.append(vals.get(m.group(1)));
                    flush(root, buf, st);
                    i = m.end() - 1;
                    continue;
                }
            }

            if (ch == '&' && i + 1 < text.length() && isCodeStart(text, i)) {
                char c = Character.toLowerCase(text.charAt(i + 1));
                ChatFormatting code = Compat.byCode(c);
                if (code != null || c == 'r') {
                    flush(root, buf, st);
                    i++; // skip the code character
                    if (c == 'r') {
                        st.clear(base);
                    } else if (Compat.isColor(code)) {
                        st.clear(code); // a color code also clears formats, like vanilla
                    } else {
                        switch (code) {
                            case BOLD -> st.bold = true;
                            case ITALIC -> st.italic = true;
                            case UNDERLINE -> st.underline = true;
                            case STRIKETHROUGH -> st.strike = true;
                            case OBFUSCATED -> st.obfuscated = true;
                            default -> { }
                        }
                    }
                    continue;
                }
            }
            buf.append(ch);
        }
        flush(root, buf, st);
        return root;
    }

    /** A code is only recognized at the start of a line/word; "Q&A" stays as typed. */
    private static boolean isCodeStart(String text, int i) {
        if (i == 0) {
            return true;
        }
        return Character.isWhitespace(text.charAt(i - 1));
    }

    private static void flush(MutableComponent root, StringBuilder buf, Look st) {
        if (buf.length() == 0) {
            return;
        }
        ChatFormatting color = st.color;
        boolean bold = st.bold, italic = st.italic, underline = st.underline,
                strike = st.strike, obfuscated = st.obfuscated;
        root.append(Component.literal(buf.toString()).withStyle(style -> {
            if (color != null) style = style.withColor(color);
            if (bold) style = style.withBold(true);
            if (italic) style = style.withItalic(true);
            if (underline) style = style.withUnderlined(true);
            if (strike) style = style.withStrikethrough(true);
            if (obfuscated) style = style.withObfuscated(true);
            return style;
        }));
        buf.setLength(0);
    }
}

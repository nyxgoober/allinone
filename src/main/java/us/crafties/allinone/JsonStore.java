package us.crafties.allinone;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

public final class JsonStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Gson COMPACT = new Gson();

    private JsonStore() {}

    /** A loaded value plus whether the on-disk file had to be discarded as broken. */
    public record Result<T>(T value, boolean broken) {}

    public static <T> T load(Path file, Type type, Supplier<T> fallback) {
        return loadResult(file, type, fallback).value();
    }

    public static <T> Result<T> loadResult(Path file, Type type, Supplier<T> fallback) {
        if (!Files.exists(file)) {
            T fresh = fallback.get();
            save(file, fresh);
            return new Result<>(fresh, false);
        }
        try {
            T value = GSON.fromJson(read(file), type);
            return new Result<>(value != null ? value : fallback.get(), false);
        } catch (Exception e) {
            backupBroken(file, e);
            return new Result<>(fallback.get(), true);
        }
    }

    /**
     * Like {@link #loadResult}, but afterwards writes the file back if settings are missing from it (for example
     * after an update added new ones), so owners can see and edit them. The old file is kept as .bak first.
     * A file that cannot be parsed is never overwritten; a .broken copy is kept instead.
     */
    public static <T> T loadAndComplete(Path file, Type type, Supplier<T> fallback, UnaryOperator<T> normalize) {
        return loadAndCompleteResult(file, type, fallback, normalize).value();
    }

    public static <T> Result<T> loadAndCompleteResult(Path file, Type type, Supplier<T> fallback,
                                                      UnaryOperator<T> normalize) {
        if (!Files.exists(file)) {
            T fresh = normalize.apply(fallback.get());
            save(file, fresh);
            return new Result<>(fresh, false);
        }
        String original;
        T value;
        try {
            original = read(file);
            value = GSON.fromJson(original, type);
        } catch (Exception e) {
            backupBroken(file, e);
            return new Result<>(normalize.apply(fallback.get()), true);
        }
        value = normalize.apply(value != null ? value : fallback.get());
        try {
            // Compare as JSON trees so spacing and key order in the owner's file don't matter.
            if (!JsonParser.parseString(original).equals(JsonParser.parseString(GSON.toJson(value, type)))) {
                backup(file, ".bak");
                save(file, value);
                AllinoneMod.LOGGER.info("Added missing settings to {} (previous version saved as {}.bak)",
                        file.getFileName(), file.getFileName());
            }
        } catch (Exception e) {
            AllinoneMod.LOGGER.warn("Could not check {} for missing settings", file, e);
        }
        return new Result<>(value, false);
    }

    /** Keeps an unreadable file for the owner; it is never overwritten with defaults. */
    public static void backupBroken(Path file, Exception e) {
        AllinoneMod.LOGGER.error("Could not read {}. A copy was kept as {}.broken and the last good settings are used.",
                file, file.getFileName(), e);
        backup(file, ".broken");
    }

    public static void backup(Path file, String suffix) {
        try {
            Files.copy(file, file.resolveSibling(file.getFileName() + suffix), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // nothing more we can do
        }
    }

    private static String read(Path file) throws IOException {
        return stripBom(Files.readString(file));
    }

    /** Notepad on Windows saves UTF-8 with a byte-order mark; Gson does not skip it. */
    public static String stripBom(String text) {
        return !text.isEmpty() && text.charAt(0) == '\uFEFF' ? text.substring(1) : text;
    }

    public static String toJson(Object value) {
        return COMPACT.toJson(value);
    }

    public static <T> T fromJson(String json, Class<T> type) {
        return COMPACT.fromJson(stripBom(json), type);
    }

    public static synchronized void save(Path file, Object data) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tmp)) {
                GSON.toJson(data, writer);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            AllinoneMod.LOGGER.error("Could not save {}", file, e);
        }
    }
}

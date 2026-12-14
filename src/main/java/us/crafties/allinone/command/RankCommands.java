package us.crafties.allinone.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import us.crafties.allinone.AllinoneMod;
import us.crafties.allinone.ChatHandler;
import us.crafties.allinone.Compat;
import us.crafties.allinone.EditorBundle;
import us.crafties.allinone.Lang;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.server.level.ServerPlayer;

public final class RankCommands {
    private static final SuggestionProvider<CommandSourceStack> RANKS =
            (ctx, b) -> SharedSuggestionProvider.suggest(AllinoneMod.ranks().rankNames(), b);

    private RankCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("rank").requires(src -> Cmd.enabled("rank"))
                .then(Commands.literal("list")
                        .executes(c -> Msg.ok(c.getSource(), "rank.list",
                                "list", String.join(", ", AllinoneMod.ranks().rankNames()))))
                .then(Commands.literal("info")
                        .executes(c -> info(c.getSource(), Compat.name(c.getSource().getPlayerOrException()),
                                c.getSource().getPlayerOrException().getUUID(), c.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(Targets.NAMES)
                                .executes(c -> {
                                    Targets.Target target = Targets.resolve(c.getSource(),
                                            StringArgumentType.getString(c, "player"));
                                    if (target == null) {
                                        return Msg.fail(c.getSource(), "player.unknown", "player",
                                                StringArgumentType.getString(c, "player"));
                                    }
                                    return info(c.getSource(), target.name(), target.id(), target.online());
                                })))
                .then(Commands.literal("set").requires(Cmd.perm("rank", "rank.manage"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(Targets.NAMES)
                                .then(Commands.argument("rank", StringArgumentType.word()).suggests(RANKS)
                                        .executes(c -> set(c.getSource(),
                                                StringArgumentType.getString(c, "player"),
                                                StringArgumentType.getString(c, "rank")))))));

        d.register(Commands.literal("allinone")
                .then(Commands.literal("reload").requires(Cmd.perm("allinone.reload"))
                        .executes(c -> reload(c.getSource())))
                .then(Commands.literal("editor").requires(Cmd.perm("allinone.editor"))
                        .executes(c -> editor(c.getSource())))
                .then(Commands.literal("import").requires(Cmd.perm("allinone.editor"))
                        .executes(c -> importFile(c.getSource()))
                        .then(Commands.argument("code", StringArgumentType.word())
                                .executes(c -> importCode(c.getSource(), StringArgumentType.getString(c, "code"))))));
    }

    private static int info(CommandSourceStack src, String name, java.util.UUID id, ServerPlayer online) {
        return Msg.ok(src, "rank.info", "player", name,
                "rank", AllinoneMod.ranks().rankName(id));
    }

    private static int set(CommandSourceStack src, String rawPlayer, String rawRank) {
        Targets.Target target = Targets.resolve(src, rawPlayer);
        if (target == null) {
            return Msg.fail(src, "player.unknown", "player", rawPlayer);
        }
        if (src.getEntity() != null && src.getEntity().getUUID().equals(target.id())) {
            return Msg.fail(src, "rank.self");
        }
        String rank = rawRank.toLowerCase(Locale.ROOT);
        if (!AllinoneMod.ranks().exists(rank)) {
            return Msg.fail(src, "rank.unknown", "rank", rawRank);
        }
        AllinoneMod.ranks().set(target.id(), rank);
        // Refresh command tree and team prefix for online targets after a rank change.
        if (target.online() != null) {
            src.getServer().getCommands().sendCommands(target.online());
            ChatHandler.updateTeam(target.online());
        }
        return Msg.ok(src, "rank.set", "player", target.name(), "rank", rank);
    }

    private static int editor(CommandSourceStack src) {
        String code = EditorBundle.exportCode();
        Path file = AllinoneMod.dir().resolve("editor-code.txt");
        try {
            Files.writeString(file, code);
        } catch (IOException e) {
            AllinoneMod.LOGGER.warn("Could not write {}", file, e);
        }
        if (Cmd.isConsole(src)) {
            // Printing a very large code into the console log is noisy; it is always in the file.
            Msg.ok(src, "editor.saved_console", "file", file);
        } else if (code.length() <= 4000) {
            src.sendSuccess(() -> Compat.copyable(Lang.raw("editor.copy_label"), code), false);
            Msg.ok(src, "editor.saved_player");
        } else {
            Msg.ok(src, "editor.saved_player");
            Msg.ok(src, "editor.too_long", "file", file);
        }
        String url = AllinoneMod.config().editorUrl;
        if (url != null && !url.isBlank()) {
            Msg.ok(src, "editor.step1", "url", url);
        }
        return Msg.ok(src, "editor.step2");
    }

    private static int importFile(CommandSourceStack src) {
        Path file = AllinoneMod.dir().resolve("editor-import.txt");
        try {
            return importCode(src, Files.readString(file).trim());
        } catch (IOException e) {
            return Msg.fail(src, "import.no_code");
        }
    }

    private static int importCode(CommandSourceStack src, String code) {
        try {
            EditorBundle.Result result = EditorBundle.importCode(code);
            for (ServerPlayer p : src.getServer().getPlayerList().getPlayers()) {
                src.getServer().getCommands().sendCommands(p);
                ChatHandler.updateTeam(p);
            }
            return Msg.ok(src, result.config() ? "import.done_config" : "import.done",
                    "count", result.ranks());
        } catch (IllegalArgumentException e) {
            return Msg.failText(src, e.getMessage());
        }
    }

    private static int reload(CommandSourceStack src) {
        List<String> failed = AllinoneMod.reload();
        for (ServerPlayer p : src.getServer().getPlayerList().getPlayers()) {
            src.getServer().getCommands().sendCommands(p);
            ChatHandler.updateTeam(p);
        }
        if (failed.isEmpty()) {
            return Msg.ok(src, "reload.done");
        }
        return Msg.fail(src, "reload.partial", "files", String.join(", ", failed));
    }
}

package us.crafties.allinone.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import us.crafties.allinone.AllinoneMod;
import us.crafties.allinone.Compat;
import us.crafties.allinone.Durations;
import us.crafties.allinone.Lang;
import us.crafties.allinone.ModerationManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.server.level.ServerPlayer;

public final class ModerationCommands {
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(?:\\.\\d{1,3}){3}");
    private static final SuggestionProvider<CommandSourceStack> MUTED =
            (ctx, b) -> SharedSuggestionProvider.suggest(AllinoneMod.moderation().mutedNames(), b);
    private static final SuggestionProvider<CommandSourceStack> BANNED =
            (ctx, b) -> SharedSuggestionProvider.suggest(AllinoneMod.moderation().bannedNames(), b);
    private static final SuggestionProvider<CommandSourceStack> IPS =
            (ctx, b) -> SharedSuggestionProvider.suggest(AllinoneMod.moderation().bannedIps(), b);

    private ModerationCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        // /mute <player> [duration] [reason...]. With no explicit reason, an invalid "duration" is the reason.
        d.register(Commands.literal("mute").requires(Cmd.perm("mute", "mod.mute"))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(Targets.NAMES)
                        .executes(c -> mute(c, "perm", Lang.raw("mod.no_reason"), false))
                        .then(Commands.argument("duration", StringArgumentType.word())
                                .executes(c -> mute(c, StringArgumentType.getString(c, "duration"),
                                        Lang.raw("mod.no_reason"), false))
                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                        .executes(c -> mute(c, StringArgumentType.getString(c, "duration"),
                                                StringArgumentType.getString(c, "reason"), true))))));

        d.register(Commands.literal("unmute").requires(Cmd.perm("unmute", "mod.mute"))
                .then(Commands.argument("name", StringArgumentType.word()).suggests(MUTED)
                        .executes(c -> {
                            String name = StringArgumentType.getString(c, "name");
                            Targets.Target target = Targets.resolve(c.getSource(), name);
                            boolean removed = target != null && AllinoneMod.moderation().unmute(target.id());
                            if (!removed) removed = AllinoneMod.moderation().unmute(name);
                            return removed ? Msg.ok(c.getSource(), "unmute.done", "name", name)
                                    : Msg.fail(c.getSource(), "unmute.not_muted", "name", name);
                        })));

        // /warn <player> <reason...>, /warnings <player>
        d.register(Commands.literal("warn").requires(Cmd.perm("warn", "mod.warn"))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(Targets.NAMES)
                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                .executes(ModerationCommands::warn))));

        d.register(Commands.literal("warnings").requires(Cmd.perm("warnings", "mod.warn"))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(Targets.NAMES)
                        .executes(ModerationCommands::warnings)));

        // /tempban <player> <duration|perm> [reason...]  (separate from vanilla /ban)
        d.register(Commands.literal("tempban").requires(Cmd.perm("tempban", "mod.tempban"))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(Targets.NAMES)
                        .then(Commands.argument("duration", StringArgumentType.word())
                                .executes(c -> ban(c, StringArgumentType.getString(c, "duration"),
                                        Lang.raw("mod.no_reason")))
                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                        .executes(c -> ban(c, StringArgumentType.getString(c, "duration"),
                                                StringArgumentType.getString(c, "reason")))))));

        d.register(Commands.literal("untempban").requires(Cmd.perm("untempban", "mod.tempban"))
                .then(Commands.argument("name", StringArgumentType.word()).suggests(BANNED)
                        .executes(c -> {
                            String name = StringArgumentType.getString(c, "name");
                            Targets.Target target = Targets.resolve(c.getSource(), name);
                            boolean removed = target != null && AllinoneMod.moderation().unban(target.id());
                            if (!removed) removed = AllinoneMod.moderation().unban(name);
                            return removed ? Msg.ok(c.getSource(), "unban.done", "name", name)
                                    : Msg.fail(c.getSource(), "unban.not_banned", "name", name);
                        })));

        // IP bans stop alts that reconnect with a fresh UUID.
        d.register(Commands.literal("banip").requires(Cmd.perm("banip", "mod.banip"))
                .then(Commands.argument("target", StringArgumentType.word()).suggests(Targets.NAMES)
                        .then(Commands.argument("duration", StringArgumentType.word())
                                .executes(c -> banIp(c, Lang.raw("mod.no_reason")))
                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                        .executes(c -> banIp(c, StringArgumentType.getString(c, "reason")))))));

        d.register(Commands.literal("unbanip").requires(Cmd.perm("unbanip", "mod.banip"))
                .then(Commands.argument("ip", StringArgumentType.word()).suggests(IPS)
                        .executes(c -> {
                            String ip = StringArgumentType.getString(c, "ip");
                            return AllinoneMod.moderation().unbanIp(ip)
                                    ? Msg.ok(c.getSource(), "unbanip.done", "ip", ip)
                                    : Msg.fail(c.getSource(), "unbanip.not_banned", "ip", ip);
                        })));
    }

    private static Targets.Target target(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "player");
        Targets.Target target = Targets.resolve(c.getSource(), name);
        if (target == null) {
            Msg.fail(c.getSource(), "player.unknown", "player", name);
        }
        return target;
    }

    private static boolean exempt(CommandSourceStack src, UUID target) {
        return !Cmd.isConsole(src) && AllinoneMod.ranks().has(target, "mod.exempt");
    }

    private static int mute(CommandContext<CommandSourceStack> c, String duration, String reason, boolean hasReason) {
        CommandSourceStack src = c.getSource();
        Targets.Target t = target(c);
        if (t == null) return 0;
        if (Cmd.isSelf(src, t.id())) return Msg.fail(src, "mod.self");
        long ms = Durations.parse(duration);
        if (ms < 0 && !hasReason) {
            // "/mute Steve spamming" means a permanent mute with reason "spamming".
            reason = duration;
            ms = 0;
        }
        if (ms < 0) return Msg.fail(src, "duration.invalid");
        if (exempt(src, t.id())) return Msg.fail(src, "mute.exempt", "player", t.name());
        long expires = ms == 0 ? 0 : System.currentTimeMillis() + ms;
        AllinoneMod.moderation().mute(t.id(), t.name(), reason, src.getTextName(), expires);
        String length = ms == 0 ? Lang.raw("duration.perm") : Lang.raw("duration.timed", "time", Durations.format(ms));
        if (t.online() != null) {
            Msg.tell(t.online(), ChatFormatting.RED, "mute.notice", "length", length, "reason", reason);
        }
        return Msg.ok(src, "mute.done", "player", t.name(), "length", length);
    }

    private static int warn(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        Targets.Target t = target(c);
        if (t == null) return 0;
        if (Cmd.isSelf(src, t.id())) return Msg.fail(src, "mod.self");
        String reason = StringArgumentType.getString(c, "reason");
        if (exempt(src, t.id())) return Msg.fail(src, "warn.exempt", "player", t.name());
        int count = AllinoneMod.moderation().warn(t.id(), reason, src.getTextName());
        if (t.online() != null) {
            Msg.tell(t.online(), ChatFormatting.RED, "warn.notice", "reason", reason, "count", count);
        }
        return Msg.ok(src, "warn.done", "player", t.name(), "count", count);
    }

    private static int warnings(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        Targets.Target t = target(c);
        if (t == null) return 0;
        List<ModerationManager.Warning> list = AllinoneMod.moderation().warnings(t.id());
        if (list.isEmpty()) {
            return Msg.ok(src, "warnings.none", "player", t.name());
        }
        Msg.ok(src, "warnings.header", "player", t.name(), "count", list.size());
        int start = Math.max(0, list.size() - 10);
        for (int i = start; i < list.size(); i++) {
            ModerationManager.Warning w = list.get(i);
            LocalDate date = LocalDate.ofInstant(Instant.ofEpochMilli(w.time), ZoneId.systemDefault());
            Msg.ok(src, "warnings.entry", "n", i + 1, "date", date, "reason", w.reason, "by", w.by);
        }
        return list.size();
    }

    private static int ban(CommandContext<CommandSourceStack> c, String duration, String reason) {
        CommandSourceStack src = c.getSource();
        Targets.Target t = target(c);
        if (t == null) return 0;
        if (Cmd.isSelf(src, t.id())) return Msg.fail(src, "mod.self");
        long ms = Durations.parse(duration);
        if (ms < 0) return Msg.fail(src, "duration.invalid");
        if (exempt(src, t.id())) return Msg.fail(src, "ban.exempt", "player", t.name());
        long expires = ms == 0 ? 0 : System.currentTimeMillis() + ms;
        ModerationManager.Entry entry = AllinoneMod.moderation()
                .ban(t.id(), t.name(), reason, src.getTextName(), expires);
        if (t.online() != null) {
            Compat.kick(t.online(), Lang.text("ban.kick", null, "details", ModerationManager.describe(entry)));
        }
        return ms == 0
                ? Msg.ok(src, "ban.done_perm", "player", t.name())
                : Msg.ok(src, "ban.done_timed", "player", t.name(), "time", Durations.format(ms));
    }

    private static int banIp(CommandContext<CommandSourceStack> c, String reason) {
        CommandSourceStack src = c.getSource();
        String raw = StringArgumentType.getString(c, "target");
        String ip;
        if (IPV4.matcher(raw).matches() || raw.contains(":")) {
            ip = raw;
        } else {
            Targets.Target t = Targets.resolve(src, raw);
            if (t == null) return Msg.fail(src, "player.unknown", "player", raw);
            if (Cmd.isSelf(src, t.id())) return Msg.fail(src, "mod.self");
            ip = AllinoneMod.moderation().ipOf(t.id());
        }
        if (ip == null || ip.isBlank()) return Msg.fail(src, "ip.unknown", "player", raw);
        long ms = Durations.parse(StringArgumentType.getString(c, "duration"));
        if (ms < 0) return Msg.fail(src, "duration.invalid");
        long expires = ms == 0 ? 0 : System.currentTimeMillis() + ms;
        AllinoneMod.moderation().banIp(ip, reason, src.getTextName(), expires);
        // Also disconnect anyone already connected from that address.
        MinecraftServerHolder.kickIp(ip, reason);
        return ms == 0 ? Msg.ok(src, "banip.done_perm", "ip", ip)
                : Msg.ok(src, "banip.done_timed", "ip", ip, "time", Durations.format(ms));
    }

    /** Small helper so the command class does not need to import the whole server API for one call. */
    private static final class MinecraftServerHolder {
        static void kickIp(String ip, String reason) {
            if (AllinoneMod.server() == null) return;
            for (ServerPlayer player : AllinoneMod.server().getPlayerList().getPlayers()) {
                if (ip.equals(player.getIpAddress())) {
                    Compat.kick(player, Lang.text("ban.kick", null, "details", reason));
                }
            }
        }
    }
}

package us.crafties.allinone.command;

import us.crafties.allinone.AllinoneMod;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

final class Cmd {
    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");

    private Cmd() {}

    /** Command is usable when it is not disabled in config.json and the source has the permission. */
    static Predicate<CommandSourceStack> perm(String command, String node, String... aliases) {
        return src -> enabled(command, aliases) && AllinoneMod.ranks().has(src, node);
    }

    /** True only when the viewer has streamer mode on and the feature itself is enabled. */
    static boolean streamer(CommandSourceStack src) {
        return enabled("streamer") && src.getEntity() instanceof ServerPlayer player
                && AllinoneMod.streamer().isOn(player.getUUID());
    }

    static boolean enabled(String command, String... aliases) {
        if (AllinoneMod.config() == null) return true;
        if (AllinoneMod.config().isDisabled(command)) return false;
        for (String alias : aliases) {
            if (AllinoneMod.config().isDisabled(alias)) return false;
        }
        return true;
    }

    static Predicate<CommandSourceStack> perm(String node) {
        return src -> AllinoneMod.ranks().has(src, node);
    }

    /** Lower-cases a home/warp name and returns null if it has illegal characters. */
    static String clean(String raw) {
        String s = raw.toLowerCase(Locale.ROOT);
        return NAME.matcher(s).matches() ? s : null;
    }

    /** A real console or command block has no executing entity; /execute as mob does. */
    static boolean isConsole(CommandSourceStack src) {
        return src.getEntity() == null;
    }

    /** True when the command would affect the player who ran it (including /execute as self). */
    static boolean isSelf(CommandSourceStack src, java.util.UUID target) {
        return src.getEntity() != null && target != null && src.getEntity().getUUID().equals(target);
    }
}

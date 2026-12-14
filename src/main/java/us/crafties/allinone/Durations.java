package us.crafties.allinone;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Durations {
    private static final Pattern TOKEN = Pattern.compile("(\\d{1,6})([smhdw])");

    private Durations() {}

    /** Returns milliseconds, 0 for permanent ("perm"), or -1 if the text is invalid. */
    public static long parse(String input) {
        String s = input.toLowerCase(Locale.ROOT);
        if (s.equals("perm") || s.equals("permanent")) {
            return 0;
        }
        Matcher m = TOKEN.matcher(s);
        long total = 0;
        int pos = 0;
        while (m.find()) {
            if (m.start() != pos) {
                return -1;
            }
            total += Long.parseLong(m.group(1)) * unit(m.group(2).charAt(0));
            pos = m.end();
        }
        return (pos == s.length() && total > 0) ? total : -1;
    }

    private static long unit(char c) {
        return switch (c) {
            case 's' -> 1_000L;
            case 'm' -> 60_000L;
            case 'h' -> 3_600_000L;
            case 'd' -> 86_400_000L;
            default -> 604_800_000L; // w
        };
    }

    public static String format(long ms) {
        long s = Math.max(1, ms / 1000);
        long d = s / 86_400;
        s %= 86_400;
        long h = s / 3_600;
        s %= 3_600;
        long m = s / 60;
        s %= 60;
        StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(Lang.raw("duration.d", "n", d)).append(' ');
        if (h > 0) sb.append(Lang.raw("duration.h", "n", h)).append(' ');
        if (m > 0) sb.append(Lang.raw("duration.m", "n", m)).append(' ');
        if (s > 0 && d == 0 && h == 0) sb.append(Lang.raw("duration.s", "n", s)).append(' ');
        return sb.toString().trim();
    }
}

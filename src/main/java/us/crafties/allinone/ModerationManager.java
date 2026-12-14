package us.crafties.allinone;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ModerationManager {
    public static final class Entry {
        public String name;
        public String reason;
        public String by;
        /** Epoch millis, 0 = permanent. */
        public long expires;
    }

    public static final class Warning {
        public String reason;
        public String by;
        public long time;
    }

    private final Database db;
    private final Map<String, Entry> mutes = new HashMap<>();
    private final Map<String, Entry> bans = new HashMap<>();
    private final Map<String, Entry> ipBans = new HashMap<>();
    private final Map<String, String> playerIps = new HashMap<>();
    private final Map<String, List<Warning>> warnings = new HashMap<>();

    public ModerationManager(Database db) throws SQLException {
        this.db = db;
        db.eachSafe("SELECT uuid, name, reason, moderator, expires FROM mutes",
                rs -> mutes.put(rs.getString(1), readEntry(rs)));
        db.eachSafe("SELECT uuid, name, reason, moderator, expires FROM bans",
                rs -> bans.put(rs.getString(1), readEntry(rs)));
        db.eachSafe("SELECT ip, name, reason, moderator, expires FROM ip_bans",
                rs -> ipBans.put(rs.getString(1), readEntry(rs)));
        db.eachSafe("SELECT uuid, ip FROM player_ips",
                rs -> playerIps.put(rs.getString(1), rs.getString(2)));
        db.eachSafe("SELECT uuid, reason, moderator, time FROM warnings ORDER BY id", rs -> {
            Warning w = new Warning();
            w.reason = rs.getString(2);
            w.by = rs.getString(3);
            w.time = rs.getLong(4);
            warnings.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(w);
        });
    }

    private static Entry readEntry(ResultSet rs) throws SQLException {
        Entry e = new Entry();
        e.name = rs.getString(2);
        e.reason = rs.getString(3);
        e.by = rs.getString(4);
        e.expires = rs.getLong(5);
        return e;
    }

    private static Entry entry(String name, String reason, String by, long expires) {
        Entry e = new Entry();
        e.name = name;
        e.reason = reason;
        e.by = by;
        e.expires = expires;
        return e;
    }

    /** Returns the entry if it is still in force; expired entries are cleaned up. */
    private Entry active(Map<String, Entry> map, String table, String key) {
        Entry e = map.get(key);
        if (e == null) {
            return null;
        }
        if (e.expires != 0 && e.expires <= System.currentTimeMillis()) {
            map.remove(key);
            db.update("DELETE FROM " + table + " WHERE " + (table.equals("ip_bans") ? "ip" : "uuid") + " = ?", key);
            return null;
        }
        return e;
    }

    /** Finds one entry by its stored name, not every account that once used it. */
    private static String keyByName(Map<String, Entry> map, String name) {
        if (name == null) return null;
        for (Map.Entry<String, Entry> e : map.entrySet()) {
            if (e.getValue().name != null && e.getValue().name.equalsIgnoreCase(name)) {
                return e.getKey();
            }
        }
        return null;
    }

    private boolean remove(Map<String, Entry> map, String table, String key) {
        if (key == null || map.remove(key) == null) return false;
        db.update("DELETE FROM " + table + " WHERE " + (table.equals("ip_bans") ? "ip" : "uuid") + " = ?", key);
        return true;
    }

    // ---- mutes ----

    public Entry activeMute(UUID id) {
        return active(mutes, "mutes", id.toString());
    }

    public void mute(UUID id, String name, String reason, String by, long expires) {
        mutes.put(id.toString(), entry(name, reason, by, expires));
        db.update("INSERT OR REPLACE INTO mutes (uuid, name, reason, moderator, expires) VALUES (?,?,?,?,?)",
                id.toString(), name, reason, by, expires);
    }

    public boolean unmute(UUID id) {
        return remove(mutes, "mutes", id.toString());
    }

    public boolean unmute(String name) {
        return remove(mutes, "mutes", keyByName(mutes, name));
    }

    public List<String> mutedNames() {
        return mutes.values().stream().map(e -> e.name).toList();
    }

    // ---- bans ----

    public Entry activeBan(UUID id) {
        return active(bans, "bans", id.toString());
    }

    public Entry ban(UUID id, String name, String reason, String by, long expires) {
        Entry e = entry(name, reason, by, expires);
        bans.put(id.toString(), e);
        db.update("INSERT OR REPLACE INTO bans (uuid, name, reason, moderator, expires) VALUES (?,?,?,?,?)",
                id.toString(), name, reason, by, expires);
        return e;
    }

    public boolean unban(UUID id) {
        return remove(bans, "bans", id.toString());
    }

    public boolean unban(String name) {
        return remove(bans, "bans", keyByName(bans, name));
    }

    public List<String> bannedNames() {
        return bans.values().stream().map(e -> e.name).toList();
    }

    // ---- IP bans ----

    public Entry activeIpBan(String ip) {
        return active(ipBans, "ip_bans", ip);
    }

    public void banIp(String ip, String reason, String by, long expires) {
        ipBans.put(ip, entry(ip, reason, by, expires));
        db.update("INSERT OR REPLACE INTO ip_bans (ip, name, reason, moderator, expires) VALUES (?,?,?,?,?)",
                ip, ip, reason, by, expires);
    }

    public boolean unbanIp(String ip) {
        return remove(ipBans, "ip_bans", ip);
    }

    public List<String> bannedIps() {
        return ipBans.values().stream().map(e -> e.name).toList();
    }

    /** Remembers the last address a player joined from, so /banip can target by player name. */
    public void seenIp(UUID id, String ip) {
        if (ip == null) return;
        playerIps.put(id.toString(), ip);
        db.update("INSERT OR REPLACE INTO player_ips (uuid, ip) VALUES (?, ?)", id.toString(), ip);
    }

    public String ipOf(UUID id) {
        return playerIps.get(id.toString());
    }

    /** Keeps punishment suggestions and listings in sync when a player renames. */
    public void rename(UUID id, String name) {
        String key = id.toString();
        for (Map<String, Entry> map : List.of(mutes, bans)) {
            Entry e = map.get(key);
            if (e != null && !name.equals(e.name)) {
                e.name = name;
                String table = map == mutes ? "mutes" : "bans";
                db.update("UPDATE " + table + " SET name = ? WHERE uuid = ?", name, key);
            }
        }
    }

    // ---- warnings ----

    public int warn(UUID id, String reason, String by) {
        Warning w = new Warning();
        w.reason = reason;
        w.by = by;
        w.time = System.currentTimeMillis();
        List<Warning> list = warnings.computeIfAbsent(id.toString(), k -> new ArrayList<>());
        list.add(w);
        db.update("INSERT INTO warnings (uuid, reason, moderator, time) VALUES (?,?,?,?)",
                id.toString(), reason, by, w.time);
        return list.size();
    }

    public List<Warning> warnings(UUID id) {
        return warnings.getOrDefault(id.toString(), List.of());
    }

    // ---- text ----

    public static String describe(Entry e) {
        String when = e.expires == 0
                ? Lang.raw("mod.describe.permanent")
                : Lang.raw("mod.describe.expires", "time", Durations.format(e.expires - System.currentTimeMillis()));
        return Lang.raw("mod.describe", "reason", e.reason, "when", when);
    }
}

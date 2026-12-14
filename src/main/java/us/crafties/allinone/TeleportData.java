package us.crafties.allinone;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

public final class TeleportData {
    private final Database db;
    private final Map<String, Map<String, Loc>> homes = new HashMap<>();
    private final Map<String, Loc> warps = new TreeMap<>();
    private final Map<UUID, Loc> back = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<String, UUID> byName = new HashMap<>();

    public TeleportData(Database db) throws SQLException {
        this.db = db;
        db.eachSafe("SELECT uuid, name, dim, x, y, z, yaw, pitch FROM homes",
                rs -> homes.computeIfAbsent(rs.getString(1), k -> new TreeMap<>())
                        .put(rs.getString(2), read(rs, 3)));
        db.eachSafe("SELECT uuid, name FROM player_names", rs -> {
            UUID id = UUID.fromString(rs.getString(1));
            String name = rs.getString(2);
            names.put(id, name);
            byName.put(name.toLowerCase(Locale.ROOT), id);
        });
        db.eachSafe("SELECT name, dim, x, y, z, yaw, pitch FROM warps",
                rs -> warps.put(rs.getString(1), read(rs, 2)));
        db.eachSafe("SELECT uuid, dim, x, y, z, yaw, pitch FROM back_locations",
                rs -> back.put(UUID.fromString(rs.getString(1)), read(rs, 2)));
    }

    private static Loc read(ResultSet rs, int i) throws SQLException {
        Loc loc = new Loc();
        loc.dim = rs.getString(i);
        loc.x = rs.getDouble(i + 1);
        loc.y = rs.getDouble(i + 2);
        loc.z = rs.getDouble(i + 3);
        loc.yaw = (float) rs.getDouble(i + 4);
        loc.pitch = (float) rs.getDouble(i + 5);
        return loc;
    }

    // ---- known players (so homes can be looked up by name, also when offline) ----

    /** Remembers the name a player joined with. */
    public void seen(UUID id, String name) {
        String old = names.put(id, name);
        if (name.equals(old)) {
            return;
        }
        String oldKey = old == null ? null : old.toLowerCase(Locale.ROOT);
        // Only remove the old mapping if it still points at this player: another account may have
        // taken that name in the meantime.
        if (oldKey != null && id.equals(byName.get(oldKey))) {
            byName.remove(oldKey);
        }
        byName.put(name.toLowerCase(Locale.ROOT), id);
        db.update("INSERT OR REPLACE INTO player_names (uuid, name) VALUES (?, ?)", id.toString(), name);
    }

    /** The player's UUID if they have joined since this feature was added, else null. */
    public UUID uuidOf(String name) {
        return byName.get(name.toLowerCase(Locale.ROOT));
    }

    public String nameOf(UUID id) {
        return names.getOrDefault(id, id.toString());
    }

    public Collection<String> knownNames() {
        return List.copyOf(new LinkedHashSet<>(names.values()));
    }

    // ---- homes ----

    public Map<String, Loc> homes(UUID id) {
        Map<String, Loc> m = homes.get(id.toString());
        return m != null ? m : Map.of();
    }

    public void setHome(UUID id, String name, Loc l) {
        homes.computeIfAbsent(id.toString(), k -> new TreeMap<>()).put(name, l);
        db.update("INSERT OR REPLACE INTO homes (uuid, name, dim, x, y, z, yaw, pitch) VALUES (?,?,?,?,?,?,?,?)",
                id.toString(), name, l.dim, l.x, l.y, l.z, (double) l.yaw, (double) l.pitch);
    }

    public boolean deleteHome(UUID id, String name) {
        Map<String, Loc> m = homes.get(id.toString());
        if (m == null || m.remove(name) == null) {
            return false;
        }
        db.update("DELETE FROM homes WHERE uuid = ? AND name = ?", id.toString(), name);
        return true;
    }

    // ---- warps ----

    public Loc warp(String name) {
        return warps.get(name);
    }

    public List<String> warpNames() {
        return List.copyOf(warps.keySet());
    }

    public void setWarp(String name, Loc l) {
        warps.put(name, l);
        db.update("INSERT OR REPLACE INTO warps (name, dim, x, y, z, yaw, pitch) VALUES (?,?,?,?,?,?,?)",
                name, l.dim, l.x, l.y, l.z, (double) l.yaw, (double) l.pitch);
    }

    public boolean deleteWarp(String name) {
        if (warps.remove(name) == null) {
            return false;
        }
        db.update("DELETE FROM warps WHERE name = ?", name);
        return true;
    }

    // ---- /back ----

    public Loc back(UUID id) {
        return back.get(id);
    }

    public void setBack(UUID id, Loc loc) {
        back.put(id, loc);
        db.update("INSERT OR REPLACE INTO back_locations (uuid, dim, x, y, z, yaw, pitch) VALUES (?,?,?,?,?,?,?)",
                id.toString(), loc.dim, loc.x, loc.y, loc.z, (double) loc.yaw, (double) loc.pitch);
    }
}

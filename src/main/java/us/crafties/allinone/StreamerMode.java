package us.crafties.allinone;

import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Players who turned on streamer mode: sensitive values (coordinates...) are shown as *** to them. */
public final class StreamerMode {
    private final Database db;
    private final Set<UUID> on = ConcurrentHashMap.newKeySet();

    public StreamerMode(Database db) throws SQLException {
        this.db = db;
        db.each("SELECT uuid FROM streamer_mode", rs -> on.add(UUID.fromString(rs.getString(1))));
    }

    public boolean isOn(UUID id) {
        return on.contains(id);
    }

    public void set(UUID id, boolean value) {
        if (value) {
            on.add(id);
            db.update("INSERT OR REPLACE INTO streamer_mode (uuid) VALUES (?)", id.toString());
        } else {
            on.remove(id);
            db.update("DELETE FROM streamer_mode WHERE uuid = ?", id.toString());
        }
    }
}

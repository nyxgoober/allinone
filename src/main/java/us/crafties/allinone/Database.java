package us.crafties.allinone;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/**
 * SQLite storage. All managers cache data in memory at startup. Writes are synchronous so a hard
 * crash or power loss cannot discard a recent home, rank or punishment.
 */
public final class Database {
    private static final int SCHEMA_VERSION = 4;

    @FunctionalInterface
    public interface RowHandler {
        void handle(ResultSet rs) throws SQLException;
    }

    private final Connection conn;

    private Database(Connection conn) {
        this.conn = conn;
    }

    public static Database open(Path file) throws Exception {
        Files.createDirectories(file.getParent());
        // sqlite-jdbc extracts its native library into java.io.tmpdir. On Termux (Android libc) that
        // directory can be awkward, so use our own writable config folder unless the owner chose one.
        if (System.getProperty("org.sqlite.tmpdir") == null) {
            System.setProperty("org.sqlite.tmpdir", file.getParent().toString());
        }
        Connection c;
        try {
            // Use the driver directly: ServiceLoader discovery is unreliable under Fabric's classloader.
            c = new org.sqlite.JDBC().connect("jdbc:sqlite:" + file.toAbsolutePath(), new Properties());
        } catch (LinkageError e) {
            throw new SQLException("SQLite native library could not be loaded. On Termux, install a "
                    + "bionic-compatible sqlite-jdbc or set -Dorg.sqlite.tmpdir to a writable directory.", e);
        }
        if (c == null) {
            throw new SQLException("SQLite driver rejected the database URL");
        }
        try {
            try (Statement st = c.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL");
                st.execute("PRAGMA synchronous=FULL");
            }
            int version;
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("PRAGMA user_version")) {
                version = rs.getInt(1);
            }
            if (version > SCHEMA_VERSION) {
                // A downgrade must not brick the server. Preserve the newer file and start clean.
                c.close();
                quarantineNewer(file, version);
                return open(file);
            }
            Database db = new Database(c);
            db.migrate(version);
            return db;
        } catch (Exception e) {
            try {
                c.close();
            } catch (SQLException ignored) {
                // nothing more we can do
            }
            throw e;
        }
    }

    private static void quarantineNewer(Path file, int version) throws IOException {
        String suffix = ".newer-" + version;
        AllinoneMod.LOGGER.error("{} was created by a newer version (schema {}); this build supports {}. "
                + "It was renamed to {}{} and a new database will be created.",
                file.getFileName(), version, SCHEMA_VERSION, file.getFileName(), suffix);
        move(file, file.resolveSibling(file.getFileName() + suffix));
        moveWalm(file, "-wal");
        moveWalm(file, "-shm");
    }

    private static void moveWalm(Path file, String suffix) throws IOException {
        Path side = file.resolveSibling(file.getFileName() + suffix);
        if (Files.exists(side)) {
            move(side, side.resolveSibling(side.getFileName() + ".newer"));
        }
    }

    private static void move(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    private void migrate(int version) throws SQLException {
        conn.setAutoCommit(false);
        try (Statement st = conn.createStatement()) {
            if (version < 1) {
                st.executeUpdate("CREATE TABLE player_ranks ("
                        + "uuid TEXT PRIMARY KEY, rank_name TEXT NOT NULL)");
                st.executeUpdate("CREATE TABLE homes ("
                        + "uuid TEXT NOT NULL, name TEXT NOT NULL, dim TEXT NOT NULL, "
                        + "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, "
                        + "yaw REAL NOT NULL, pitch REAL NOT NULL, PRIMARY KEY (uuid, name))");
                st.executeUpdate("CREATE TABLE warps ("
                        + "name TEXT PRIMARY KEY, dim TEXT NOT NULL, "
                        + "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, "
                        + "yaw REAL NOT NULL, pitch REAL NOT NULL)");
                st.executeUpdate("CREATE TABLE mutes ("
                        + "uuid TEXT PRIMARY KEY, name TEXT, reason TEXT, moderator TEXT, expires INTEGER NOT NULL)");
                st.executeUpdate("CREATE TABLE bans ("
                        + "uuid TEXT PRIMARY KEY, name TEXT, reason TEXT, moderator TEXT, expires INTEGER NOT NULL)");
                st.executeUpdate("CREATE TABLE warnings ("
                        + "id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, "
                        + "reason TEXT, moderator TEXT, time INTEGER NOT NULL)");
                st.executeUpdate("CREATE INDEX idx_warnings_uuid ON warnings (uuid)");
            }
            if (version < 2) {
                st.executeUpdate("CREATE TABLE player_names (uuid TEXT PRIMARY KEY, name TEXT NOT NULL)");
            }
            if (version < 3) {
                st.executeUpdate("CREATE TABLE streamer_mode (uuid TEXT PRIMARY KEY)");
            }
            if (version < 4) {
                st.executeUpdate("CREATE TABLE back_locations ("
                        + "uuid TEXT PRIMARY KEY, dim TEXT NOT NULL, "
                        + "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, "
                        + "yaw REAL NOT NULL, pitch REAL NOT NULL)");
                st.executeUpdate("CREATE TABLE ip_bans ("
                        + "ip TEXT PRIMARY KEY, name TEXT, reason TEXT, moderator TEXT, expires INTEGER NOT NULL)");
                st.executeUpdate("CREATE TABLE player_ips (uuid TEXT PRIMARY KEY, ip TEXT NOT NULL)");
            }
            st.execute("PRAGMA user_version = " + SCHEMA_VERSION);
            conn.commit();
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(true);
        }
    }

    /** Synchronous read, meant for startup loading. */
    public synchronized void each(String sql, RowHandler handler, Object... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    handler.handle(rs);
                }
            }
        }
    }

    /**
     * Like {@link #each}, but skips bad rows (for example a hand-edited, non-UUID key) instead of
     * preventing the server from starting.
     */
    public void eachSafe(String sql, RowHandler handler, Object... params) throws SQLException {
        each(sql, rs -> {
            try {
                handler.handle(rs);
            } catch (RuntimeException e) {
                AllinoneMod.LOGGER.warn("Skipped a bad row while loading from the database", e);
            }
        }, params);
    }

    /** Synchronous write. Durability is preferred here: an async queue can lose writes in a crash. */
    public synchronized void update(String sql, Object... params) {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            ps.executeUpdate();
        } catch (SQLException e) {
            AllinoneMod.LOGGER.error("Database write failed: {}", sql, e);
        }
    }

    /** Flushes WAL and closes the connection so singleplayer worlds can be left cleanly. */
    public synchronized void close() {
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
        } catch (SQLException e) {
            AllinoneMod.LOGGER.warn("Could not checkpoint the database", e);
        }
        try {
            conn.close();
        } catch (SQLException e) {
            AllinoneMod.LOGGER.error("Error closing database", e);
        }
    }

    private static void bind(PreparedStatement ps, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
    }
}

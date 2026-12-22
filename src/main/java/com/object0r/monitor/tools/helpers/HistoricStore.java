package com.object0r.monitor.tools.helpers;

import com.object0r.monitor.tools.datatypes.HistoricCheckpoint;
import com.object0r.monitor.tools.datatypes.HistoricValue;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** One connection per runner. BEGIN IMMEDIATE also serializes read/modify/write across JVMs. */
final class HistoricStore implements AutoCloseable
{
    private final Connection db;
    private final PreparedStatement baseline, current, legacy, mirror, upsert, archive;
    private final Statement transaction;

    HistoricStore(Path file) throws Exception
    {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Class.forName("org.sqlite.JDBC");
        db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
        try
        {
            transaction = db.createStatement();
            transaction.execute("PRAGMA busy_timeout=15000");
            transaction.execute("PRAGMA journal_mode=WAL");
            transaction.execute("PRAGMA synchronous=NORMAL");
            transaction.execute("PRAGMA cache_size=-20000");
            initialize();
            baseline = db.prepareStatement("SELECT value,value_at FROM current_values WHERE key=? AND legacy_dirty=0");
            current = db.prepareStatement("SELECT * FROM current_values WHERE key=?");
            legacy = db.prepareStatement("SELECT value FROM [values] WHERE key=?");
            mirror = db.prepareStatement("INSERT OR REPLACE INTO [values](key,value) VALUES (?,?)");
            upsert = db.prepareStatement("INSERT INTO current_values " +
                    "(key,value,value_at,checkpoint,first_seen_at,last_value,last_observed_at,last_changed_at," +
                    "last_increased_at,last_decreased_at,min_value,min_at,max_value,max_at,observation_count,increase_count,decrease_count) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(key) DO UPDATE SET " +
                    "value=excluded.value,value_at=excluded.value_at,checkpoint=excluded.checkpoint," +
                    "last_value=excluded.last_value,last_observed_at=excluded.last_observed_at,last_changed_at=excluded.last_changed_at," +
                    "last_increased_at=excluded.last_increased_at,last_decreased_at=excluded.last_decreased_at," +
                    "min_value=excluded.min_value,min_at=excluded.min_at,max_value=excluded.max_value,max_at=excluded.max_at," +
                    "observation_count=excluded.observation_count,increase_count=excluded.increase_count," +
                    "decrease_count=excluded.decrease_count,legacy_dirty=0");
            archive = db.prepareStatement("INSERT INTO checkpoints " +
                    "(key,version,created_at,reason,value,previous_value,previous_value_at," +
                    "min_value,min_at,max_value,max_at,observation_count,increase_count,decrease_count," +
                    "last_value,last_observed_at,last_changed_at,last_increased_at,last_decreased_at) " +
                    "SELECT ?,?,?,?,?,value,value_at,min_value,min_at,max_value,max_at," +
                    "coalesce(observation_count,0),coalesce(increase_count,0),coalesce(decrease_count,0)," +
                    "last_value,last_observed_at,last_changed_at,last_increased_at,last_decreased_at " +
                    "FROM (SELECT 1) LEFT JOIN current_values ON key=?");
        }
        catch (Exception failure)
        {
            db.close();
            throw failure;
        }
    }

    private void initialize() throws Exception
    {
        try (ResultSet rs = transaction.executeQuery("PRAGMA user_version"))
        {
            int version = rs.getInt(1);
            if (version == 1) return;
            if (version != 0) throw new SQLException("Unsupported historic database version " + version);
        }
        write(() -> {
            transaction.execute("CREATE TABLE IF NOT EXISTS [values](key TEXT,value TEXT)");
            transaction.execute("CREATE UNIQUE INDEX IF NOT EXISTS [key] ON [values](key)");
            String stats = "last_value TEXT,last_observed_at INTEGER,last_changed_at INTEGER," +
                    "last_increased_at INTEGER,last_decreased_at INTEGER,min_value TEXT,min_at INTEGER," +
                    "max_value TEXT,max_at INTEGER,observation_count INTEGER NOT NULL," +
                    "increase_count INTEGER NOT NULL,decrease_count INTEGER NOT NULL";
            transaction.execute("CREATE TABLE IF NOT EXISTS current_values(" +
                    "key TEXT PRIMARY KEY,value TEXT,value_at INTEGER NOT NULL,checkpoint INTEGER NOT NULL DEFAULT 0," +
                    "first_seen_at INTEGER NOT NULL,legacy_dirty INTEGER NOT NULL DEFAULT 0," + stats + ") WITHOUT ROWID");
            transaction.execute("CREATE TABLE IF NOT EXISTS checkpoints(" +
                    "key TEXT NOT NULL,version INTEGER NOT NULL CHECK(version>0),reason TEXT,created_at INTEGER NOT NULL," +
                    "value TEXT,previous_value TEXT,previous_value_at INTEGER," + stats + ",PRIMARY KEY(key,version)) WITHOUT ROWID");
            // Old binaries use INSERT OR REPLACE. Flag just that key for re-import on upgrade.
            // Our own writes clear the flag in the same transaction.
            for (String event : new String[]{"INSERT", "UPDATE"})
                transaction.execute("CREATE TRIGGER IF NOT EXISTS historic_legacy_" + event +
                        " AFTER " + event + " ON [values] BEGIN UPDATE current_values SET legacy_dirty=1 WHERE key=new.key; END");
            transaction.execute("PRAGMA user_version=1");
            return null;
        });
    }

    private interface Operation<T>
    {
        T run() throws Exception;
    }

    private <T> T write(Operation<T> op) throws Exception
    {
        transaction.execute("BEGIN IMMEDIATE");
        try
        {
            T result = op.run();
            transaction.execute("COMMIT");
            return result;
        }
        catch (Exception | Error failure)
        {
            try { transaction.execute("ROLLBACK"); }
            catch (SQLException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
    }

    private static Long timestamp(ResultSet rs, String column) throws SQLException
    {
        long time = rs.getLong(column);
        return rs.wasNull() ? null : time;
    }

    private HistoricState find(String key) throws SQLException
    {
        current.setString(1, key);
        try (ResultSet row = current.executeQuery())
        {
            if (!row.next()) return null;
            HistoricState state = new HistoricState(row.getLong("first_seen_at"));
            if (!row.getBoolean("legacy_dirty"))
                state.baseline = new HistoricValue(row.getString("value"), new Date(row.getLong("value_at")));
            state.checkpoint = row.getInt("checkpoint");
            state.lastValue = row.getString("last_value");
            state.lastObservedAt = timestamp(row, "last_observed_at");
            state.lastChangedAt = timestamp(row, "last_changed_at");
            state.lastIncreasedAt = timestamp(row, "last_increased_at");
            state.lastDecreasedAt = timestamp(row, "last_decreased_at");
            state.minValue = row.getString("min_value");
            state.maxValue = row.getString("max_value");
            state.minAt = timestamp(row, "min_at");
            state.maxAt = timestamp(row, "max_at");
            state.observations = row.getLong("observation_count");
            state.increases = row.getLong("increase_count");
            state.decreases = row.getLong("decrease_count");
            return state;
        }
    }

    private static HistoricValue decode(String text) throws Exception
    {
        try (ObjectInputStream stream = new ObjectInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(text)))
        {
            @Override
            protected Class<?> resolveClass(ObjectStreamClass descriptor) throws IOException
            {
                if (descriptor.getName().equals(HistoricValue.class.getName())) return HistoricValue.class;
                if (descriptor.getName().equals(Date.class.getName())) return Date.class;
                throw new InvalidClassException("Unexpected legacy value class");
            }
        })
        {
            HistoricValue value = (HistoricValue) stream.readObject();
            if (value == null || value.getTime() == null) throw new IOException("Missing legacy timestamp");
            return value;
        }
    }

    private HistoricState load(String key) throws Exception
    {
        HistoricState state = find(key);
        if (state != null && state.baseline != null) return state;
        legacy.setString(1, key);
        HistoricValue original;
        try (ResultSet rs = legacy.executeQuery())
        {
            if (!rs.next())
            {
                if (state != null) throw new SQLException("Missing updated legacy value");
                return null;
            }
            original = decode(rs.getString(1));
        }
        if (state == null) state = new HistoricState(System.currentTimeMillis());
        else state.observe(original, true);
        state.baseline = original;
        save(key, state, false);
        HistoricState checked = find(key);
        if (checked == null || checked.baseline == null || !Objects.equals(original.getValue(), checked.baseline.getValue())
                || !original.getTime().equals(checked.baseline.getTime()))
            throw new SQLException("Historic value migration verification failed");
        return checked;
    }

    // Scheduling and ordinary readers need neither the last sample nor the
    // statistics. For large values this avoids materializing them twice.
    synchronized HistoricValue getSaved(String key) throws Exception
    {
        baseline.setString(1, key);
        try (ResultSet rs = baseline.executeQuery())
        {
            if (rs.next()) return new HistoricValue(rs.getString(1), new Date(rs.getLong(2)));
        }
        HistoricState state = write(() -> load(key));
        return state == null ? null : state.baseline;
    }

    synchronized HistoricState read(String key) throws Exception
    {
        HistoricState state = find(key);
        if (state != null && state.baseline != null) return state;
        return write(() -> load(key));
    }

    private void save(String key, HistoricState state, boolean baselineChanged) throws Exception
    {
        if (baselineChanged)
        {
            // Keep the original table readable during rollbacks, in this same SQLite file.
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream stream = new ObjectOutputStream(bytes))
            {
                stream.writeObject(state.baseline);
            }
            mirror.setString(1, key);
            mirror.setString(2, Base64.getEncoder().encodeToString(bytes.toByteArray()));
            if (mirror.executeUpdate() != 1) throw new SQLException("Legacy baseline was not saved");
        }
        upsert.setString(1, key);
        upsert.setString(2, state.baseline.getValue());
        upsert.setLong(3, state.baseline.getTime().getTime());
        upsert.setInt(4, state.checkpoint);
        upsert.setLong(5, state.firstSeenAt);
        upsert.setString(6, state.lastValue);
        upsert.setObject(7, state.lastObservedAt);
        upsert.setObject(8, state.lastChangedAt);
        upsert.setObject(9, state.lastIncreasedAt);
        upsert.setObject(10, state.lastDecreasedAt);
        upsert.setString(11, state.minValue);
        upsert.setObject(12, state.minAt);
        upsert.setString(13, state.maxValue);
        upsert.setObject(14, state.maxAt);
        upsert.setLong(15, state.observations);
        upsert.setLong(16, state.increases);
        upsert.setLong(17, state.decreases);
        if (upsert.executeUpdate() != 1) throw new SQLException("Historic value was not saved");
    }

    synchronized void put(String key, HistoricValue value) throws Exception
    {
        write(() -> {
            HistoricState state = load(key);
            if (state == null) state = new HistoricState(System.currentTimeMillis());
            state.baseline = value;
            state.observe(value, true);
            save(key, state, true);
            return null;
        });
    }

    synchronized boolean check(String key, HistoricValue sample, int limit, TimeUnit unit, boolean numeric,
                               int version, String reason) throws Exception
    {
        if (version < 0) throw new IOException("Negative checkpoint version");
        return write(() -> {
            HistoricState state = load(key);
            if (state == null) state = new HistoricState(System.currentTimeMillis());
            if (version > state.checkpoint)
            {
                if (numeric && HistoricState.decimal(sample.getValue()) == null)
                    throw new IOException("Cannot reset a counter with a non-numeric measurement");
                archive.setString(1, key);
                archive.setInt(2, version);
                archive.setLong(3, sample.getTime().getTime());
                archive.setString(4, reason == null || reason.trim().isEmpty() ? null : reason.trim());
                archive.setString(5, sample.getValue());
                archive.setString(6, key);
                if (archive.executeUpdate() != 1) throw new SQLException("Checkpoint was not saved");
                state = new HistoricState(state.firstSeenAt);
                state.checkpoint = version;
            }

            // Preserve BaseTest's whole-unit, strictly-greater-than window and double comparison.
            HistoricValue before = state.baseline;
            // Text checks count from the last change. lastChangedAt covers baselines saved before this rule.
            if (!numeric && before != null && state.lastChangedAt != null && state.lastChangedAt > before.getTime().getTime())
                before = new HistoricValue(state.lastValue, new Date(state.lastChangedAt));
            boolean due = before != null && HistoricValuesManager.getDateDiff(before, sample, unit) > limit;
            boolean failed = due && (numeric ? before.getValueAsDouble() >= sample.getValueAsDouble()
                    : Objects.equals(before.getValue(), sample.getValue()));
            // Text checks save every change, so a value that returns to an older one is not "unchanged".
            // Numeric checks keep their window: the baseline advances only on a due increase.
            boolean advance = before == null || (due && !failed)
                    || (!numeric && !Objects.equals(before.getValue(), sample.getValue()));
            if (advance) state.baseline = sample;
            state.observe(sample, numeric);
            save(key, state, advance);
            return !failed;
        });
    }

    synchronized List<HistoricCheckpoint> checkpoints(String key, Integer version, boolean latest) throws SQLException
    {
        String sql = "SELECT version,reason,created_at,value,previous_value,previous_value_at FROM checkpoints WHERE key=?" +
                (version == null ? "" : " AND version=?") + " ORDER BY version DESC" + (latest ? " LIMIT 1" : "");
        List<HistoricCheckpoint> result = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement(sql))
        {
            query.setString(1, key);
            if (version != null) query.setInt(2, version);
            try (ResultSet rs = query.executeQuery())
            {
                while (rs.next())
                    result.add(new HistoricCheckpoint(rs.getInt(1), rs.getString(2), rs.getLong(3),
                            rs.getString(4), rs.getString(5), timestamp(rs, "previous_value_at")));
            }
        }
        return result;
    }

    @Override
    public synchronized void close() throws SQLException
    {
        db.close();
    }
}

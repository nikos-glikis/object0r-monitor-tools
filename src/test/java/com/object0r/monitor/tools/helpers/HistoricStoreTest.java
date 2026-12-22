package com.object0r.monitor.tools.helpers;

import com.object0r.monitor.tools.datatypes.HistoricCheckpoint;
import com.object0r.monitor.tools.datatypes.HistoricValue;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.nio.file.Path;
import java.nio.file.Files;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

import static java.util.concurrent.TimeUnit.HOURS;
import static org.junit.Assert.*;

public class HistoricStoreTest
{
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private Path file;
    private HistoricStore store;
    private Connection sql;

    @Before public void open() throws Exception
    {
        file = temp.getRoot().toPath().resolve("values.db");
        store = new HistoricStore(file);
        sql = DriverManager.getConnection("jdbc:sqlite:" + file);
    }

    @After public void close() throws Exception
    {
        sql.close();
        store.close();
    }

    private HistoricValue sample(String value, int hour)
    {
        return new HistoricValue(value, new java.util.Date(HOURS.toMillis(hour)));
    }

    private boolean check(String value, int hour, int version) throws Exception
    {
        return store.check("example", sample(value, hour), 6, HOURS, true, version, "cleanup " + version);
    }

    private void execute(String statement) throws SQLException
    {
        try (Statement s = sql.createStatement()) { s.execute(statement); }
    }

    private String scalar(String statement) throws SQLException
    {
        try (Statement s = sql.createStatement(); ResultSet rs = s.executeQuery(statement))
        {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    @Test public void measurementsDoNotAdvanceBaselineOrResetClock() throws Exception
    {
        assertTrue(check("100",0,0));
        assertTrue(check("110",1,0));
        assertTrue(check("90",2,0));
        assertTrue(check("90",3,0));
        assertTrue(check("95",4,0));
        assertTrue(check("95",6,0));
        assertFalse(check("95",7,0));
        HistoricState state = store.read("example");
        assertEquals("100",state.baseline.getValue());
        assertEquals(0,state.baseline.getTime().getTime());
        assertEquals("95",state.lastObservation().getValue());
        assertEquals(HOURS.toMillis(7),state.lastObservedAt.longValue());
        assertEquals(HOURS.toMillis(4),state.lastChangedAt.longValue());
        assertEquals(HOURS.toMillis(4),state.lastIncreasedAt.longValue());
        assertEquals(HOURS.toMillis(2),state.lastDecreasedAt.longValue());
        assertEquals("90",state.minValue);
        assertEquals("110",state.maxValue);
        assertEquals(HOURS.toMillis(2),state.minAt.longValue());
        assertEquals(HOURS.toMillis(1),state.maxAt.longValue());
        assertEquals(7,state.observations);
        assertEquals(2,state.increases);
        assertEquals(1,state.decreases);
        assertEquals("0",scalar("SELECT count(*) FROM checkpoints"));
        assertTrue(check("101",8,0));
        assertEquals("101",store.read("example").baseline.getValue());
    }

    @Test public void checkpointsPreservePreviousWindowAndNeverReplay() throws Exception
    {
        check("100",0,0);
        check("101",1,0);
        long first = store.read("example").firstSeenAt;
        assertTrue(check("80",2,1));
        assertEquals(1,store.read("example").observations);
        assertNull(store.read("example").lastDecreasedAt);
        assertEquals("101",scalar("SELECT max_value FROM checkpoints"));
        assertEquals("2",scalar("SELECT observation_count FROM checkpoints"));
        assertFalse(check("78",9,1));
        assertFalse(check("78",10,0));
        assertTrue(check("90",11,1));
        assertFalse(check("90",18,1));
        HistoricCheckpoint original = store.checkpoints("example",null,true).get(0);
        assertEquals("100",original.previousValue);
        assertEquals("80",original.value);
        assertEquals("cleanup 1",original.reason);
        assertEquals(0,original.previousValueAt.toEpochMilli());
        assertEquals(HOURS.toMillis(2),original.createdAt.toEpochMilli());
        assertTrue(original.report("90").contains("+10, +12.50%"));
        assertTrue(original.report("70").contains("-10, -12.50%"));
        assertTrue(check("65",19,4));
        assertFalse(check("65",26,3));
        assertEquals(2,store.checkpoints("example",null,false).size());
        assertEquals(4,store.checkpoints("example",null,true).get(0).version);
        assertEquals("80",store.checkpoints("example",1,false).get(0).value);
        assertEquals(first,store.read("example").firstSeenAt);
        assertEquals("65",store.read("example").minValue);
    }

    @Test public void freshCheckpointAndExactArithmetic() throws Exception
    {
        assertTrue(store.check("zero",sample("0",1),1,HOURS,true,3,null));
        HistoricCheckpoint cp = store.checkpoints("zero",null,true).get(0);
        assertNull(cp.reason);
        assertNull(cp.previousValue);
        assertNull(cp.previousValueAt);
        assertFalse(cp.report("1").contains("%"));
        check("9007199254740992",0,1);
        check("9007199254740993",1,1);
        assertEquals("9007199254740993",store.read("example").maxValue);
        assertTrue(store.checkpoints("example",1,false).get(0).report("9007199254740993").contains("+1,"));
        assertThrows(IOException.class, () -> check("invalid",2,2));
        assertThrows(IOException.class, () -> check("1",3,-1));
        assertEquals(1,store.read("example").checkpoint);
    }

    @Test public void textAndDirectSavesKeepOriginalTypesAndDates() throws Exception
    {
        assertNull(store.read("empty"));
        store.put("empty",sample("",1));
        assertEquals("",store.read("empty").baseline.getValue());
        String large = String.join("",Collections.nCopies(30000,"Ελληνικά 🌳\u0000"));
        store.put("κλειδί",sample(large,2));
        assertEquals(large,store.read("κλειδί").baseline.getValue());
        assertTrue(store.check("text",sample("a",0),1,HOURS,false,0,null));
        assertTrue(store.check("text",sample("b",1),1,HOURS,false,0,null));
        // It changed at 1h and again at 2h: returning to an older value is a change.
        assertTrue(store.check("text",sample("a",2),1,HOURS,false,0,null));
        assertTrue(store.check("text",sample("b",3),1,HOURS,false,1,"review"));
        assertEquals("b",store.read("text").baseline.getValue());
        assertNull(store.read("text").lastIncreasedAt);
        assertTrue(store.checkpoints("text",null,true).get(0).report("c").contains("b → c"));
        assertEquals("ok",scalar("PRAGMA integrity_check"));
    }

    @Test public void textCountsFromTheLastChange() throws Exception
    {
        assertTrue(store.check("text",sample("0",0),6,HOURS,false,0,null));
        assertTrue(store.check("text",sample("5",1),6,HOURS,false,0,null));
        assertTrue(store.check("text",sample("0",2),6,HOURS,false,0,null));
        assertTrue(store.check("text",sample("0",7),6,HOURS,false,0,null));
        assertEquals(HOURS.toMillis(2),store.read("text").baseline.getTime().getTime());
        assertFalse(store.check("text",sample("0",9),6,HOURS,false,0,null));
        assertTrue(store.check("text",sample("3",10),6,HOURS,false,0,null));
    }

    @Test public void textUsesRecordedChangeForAnOlderBaseline() throws Exception
    {
        assertTrue(store.check("text",sample("0",0),6,HOURS,false,0,null));
        // A baseline saved by the old rule: later changes were recorded but not saved as the baseline.
        execute("UPDATE current_values SET last_value='0',last_changed_at=" + HOURS.toMillis(5) + " WHERE key='text'");
        assertTrue(store.check("text",sample("0",9),6,HOURS,false,0,null));
        assertFalse(store.check("text",sample("0",12),6,HOURS,false,0,null));
    }

    @Test public void numericKeepsItsWindow() throws Exception
    {
        assertTrue(check("100",0,0));
        assertTrue(check("110",1,0));
        assertEquals("100",store.read("example").baseline.getValue());
        assertTrue(check("110",7,0));
        assertEquals("110",store.read("example").baseline.getValue());
    }

    @Test public void legacyReadAndRollbackWriteKeepCheckpointAndDoNotResetTimer() throws Exception
    {
        check("500",1,3);
        String encoded = scalar("SELECT value FROM [values] WHERE key='example'");
        try (ObjectInputStream stream = new ObjectInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded))))
        {
            HistoricValue saved = (HistoricValue)stream.readObject();
            assertEquals("500",saved.getValue());
            assertEquals(HOURS.toMillis(1),saved.getTime().getTime());
        }
        store.put("old",sample("555",3));
        execute("INSERT OR REPLACE INTO [values] SELECT 'example',value FROM [values] WHERE key='old'");
        assertEquals("555",store.read("example").baseline.getValue());
        assertEquals(3,store.read("example").checkpoint);
        assertFalse(check("555",10,3));
        assertEquals(1,store.checkpoints("example",null,false).size());
        execute("DELETE FROM current_values WHERE key='old'");
        HistoricState migrated = store.read("old");
        assertEquals("555",migrated.baseline.getValue());
        assertEquals(HOURS.toMillis(3),migrated.baseline.getTime().getTime());
        assertEquals(0,migrated.observations);
        assertNull(migrated.lastObservation());
        execute("DROP TABLE [values]");
        assertEquals("555",store.read("old").baseline.getValue());
    }

    @Test public void failureRollsBackCheckpointBaselineAndLegacyWrite() throws Exception
    {
        check("500",0,0);
        String legacy = scalar("SELECT value FROM [values] WHERE key='example'");
        execute("CREATE TRIGGER broken BEFORE INSERT ON current_values BEGIN SELECT RAISE(ABORT,'disk error'); END");
        assertThrows(SQLException.class,() -> check("1",7,2));
        assertEquals("500",store.read("example").baseline.getValue());
        assertEquals(legacy,scalar("SELECT value FROM [values] WHERE key='example'"));
        assertEquals("0",scalar("SELECT count(*) FROM checkpoints"));
        execute("DROP TRIGGER broken");
        assertTrue(check("1",8,2));
        execute("INSERT INTO [values] VALUES('bad','not serialized')");
        assertThrows(Exception.class,() -> store.read("bad"));
        assertThrows(Exception.class,() -> store.put("bad",sample("1",0)));
        assertEquals("0",scalar("SELECT count(*) FROM current_values WHERE key='bad'"));
    }

    @Test public void busyDatabaseWaitsAndNeverUsesAMissingBaseline() throws Exception
    {
        check("500",0,0);
        execute("BEGIN IMMEDIATE");
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try
        {
            Future<Boolean> result = worker.submit(() -> check("50",7,0));
            assertThrows(TimeoutException.class, () -> result.get(150,TimeUnit.MILLISECONDS));
            execute("ROLLBACK");
            assertFalse(result.get(5,TimeUnit.SECONDS));
            assertEquals("500",store.getSaved("example").getValue());
        }
        finally { worker.shutdownNow(); }
    }

    @Test public void verificationFailureDoesNotReplaceLegacyState() throws Exception
    {
        store.put("old",sample("123",1));
        execute("DELETE FROM current_values");
        execute("CREATE TRIGGER mismatch AFTER INSERT ON current_values BEGIN UPDATE current_values SET value='incorrect'; END");
        assertThrows(SQLException.class,() -> store.getSaved("old"));
        assertEquals("0",scalar("SELECT count(*) FROM current_values"));
        execute("DROP TRIGGER mismatch");
        assertEquals("123",store.getSaved("old").getValue());
        assertEquals("1",scalar("PRAGMA user_version"));
        assertFalse(Files.exists(file.resolveSibling("databases_bak")));
        execute("PRAGMA user_version=9");
        assertThrows(SQLException.class,() -> new HistoricStore(file));
        assertEquals("9",scalar("PRAGMA user_version"));
    }

    @Test public void keysAreIndependentAndFirstSeenSurvivesReopening() throws Exception
    {
        check("500",1,5);
        check("550",2,5);
        assertTrue(store.check("other",sample("1",1),6,HOURS,true,5,"different"));
        long firstSeen = store.read("example").firstSeenAt;
        store.close();
        store = new HistoricStore(file);
        assertFalse(check("400",9,5));
        assertEquals(firstSeen,store.read("example").firstSeenAt);
        assertEquals("500",store.getSaved("example").getValue());
        assertEquals("1",store.getSaved("other").getValue());
        assertEquals("2",scalar("SELECT count(*) FROM checkpoints"));
        assertEquals("5",scalar("SELECT checkpoint FROM current_values WHERE key='example'"));
    }

    @Test public void separateConnectionsRaceForOneReset() throws Exception
    {
        check("100",0,0);
        try (HistoricStore another = new HistoricStore(file))
        {
            ExecutorService pool = Executors.newFixedThreadPool(8);
            try
            {
                List<Future<Boolean>> results = new ArrayList<>();
                for (int i=0;i<80;i++)
                {
                    HistoricStore writer = i%2 == 0 ? store : another;
                    results.add(pool.submit(() -> writer.check("example",sample("1",10),6,HOURS,true,1,null)));
                }
                for (Future<Boolean> result : results) assertTrue(result.get(30,TimeUnit.SECONDS));
                assertEquals(80,store.read("example").observations);
                assertEquals("1",scalar("SELECT count(*) FROM checkpoints"));
            }
            finally { pool.shutdownNow(); }
        }
    }
}

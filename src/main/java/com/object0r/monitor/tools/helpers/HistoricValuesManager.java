package com.object0r.monitor.tools.helpers;

import com.object0r.monitor.tools.datatypes.HistoricCheckpoint;
import com.object0r.monitor.tools.datatypes.HistoricValue;
import com.object0r.toortools.helpers.DateHelper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class HistoricValuesManager
{
    private static HistoricStore store;

    private static synchronized HistoricStore store() throws Exception
    {
        if (store == null)
        {
            HistoricStore opened = new HistoricStore(Paths.get("sessions/historicValues/databases/values/values.db"));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try { opened.close(); }
                catch (SQLException failure) { failure.printStackTrace(); }
            }, "close-historic-values"));
            store = opened;
        }
        return store;
    }

    // Only the original no-throws API needs this boundary. A storage failure must
    // never look like a new variable. BaseTest reports scheduler failures too.
    public static HistoricValue getSaved(String id)
    {
        try
        {
            return store().getSaved(id);
        }
        catch (Exception failure)
        {
            throw storageFailure("read", id, failure);
        }
    }

    public static void saveValue(HistoricValue historicValue, String id)
    {
        try
        {
            store().put(id, historicValue);
        }
        catch (Exception failure)
        {
            throw storageFailure("save", id, failure);
        }
    }

    private static UncheckedIOException storageFailure(String action, String key, Exception cause)
    {
        return new UncheckedIOException("Cannot " + action + " historic value for " + key, new IOException(cause));
    }

    public static boolean check(String key, String value, int limit, TimeUnit unit, boolean numeric,
                                int version, String reason) throws Exception
    {
        return store().check(key, new HistoricValue(value), limit, unit, numeric, version, reason);
    }

    public static HistoricValue getLastObservedValue(String key) throws Exception
    {
        HistoricState state = store().read(key);
        return state == null ? null : state.lastObservation();
    }

    public static HistoricCheckpoint getLastCheckpoint(String key) throws Exception
    {
        return store().checkpoints(key, null, true).stream().findFirst().orElse(null);
    }

    public static HistoricCheckpoint getCheckpoint(String key, int version) throws Exception
    {
        return store().checkpoints(key, version, false).stream().findFirst().orElse(null);
    }

    public static List<HistoricCheckpoint> getCheckpoints(String key) throws Exception
    {
        return store().checkpoints(key, null, false);
    }

    public static BigDecimal getChangeSinceCheckpoint(String key, String current) throws Exception
    {
        HistoricCheckpoint last = getLastCheckpoint(key);
        if (last == null) return null;
        try { return last.changeSince(current); }
        catch (NumberFormatException failure) { throw new IOException("Non-numeric checkpoint for " + key, failure); }
    }

    public static String getCheckpointReport(String key, String current) throws Exception
    {
        HistoricCheckpoint last = getLastCheckpoint(key);
        return last == null ? "" : last.report(current);
    }

    public static long getDateDiff(HistoricValue hv1, HistoricValue hv2, TimeUnit timeUnit)
    {
        return DateHelper.getDateDiff(hv1.getTime(), hv2.getTime(), timeUnit);
    }

    /**
     * Returns true if the last update of the value was more tham timeUnitValue timeUnit ago.
     *
     * @param historicValue - The actual value
     * @param timeUnitValue - Time unit value. For example "20 hours" timeUnitValue is 20, and timeUnit = hours
     * @param timeUnit - Time unit value. For example "20 hours" timeUnitValue is 20, and timeUnit = hours
     * @return true if latest value is older than historic
     */
    public static boolean isValueOlderThan(HistoricValue historicValue, int timeUnitValue, TimeUnit timeUnit)
    {
        return DateHelper.getDateDiff(historicValue.getTime(),new Date(), timeUnit) > timeUnitValue;
    }
}

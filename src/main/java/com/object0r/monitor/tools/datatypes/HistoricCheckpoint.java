package com.object0r.monitor.tools.datatypes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/** A reset's fixed starting value, independent of subsequent baseline updates. */
public final class HistoricCheckpoint
{
    public final int version;
    public final String reason;
    public final Instant createdAt;
    public final String value;
    public final String previousValue;
    public final Instant previousValueAt;

    public HistoricCheckpoint(int version, String reason, long createdAt, String value, String previousValue, Long previousValueAt)
    {
        this.version = version;
        this.reason = reason;
        this.createdAt = Instant.ofEpochMilli(createdAt);
        this.value = value;
        this.previousValue = previousValue;
        this.previousValueAt = previousValueAt == null ? null : Instant.ofEpochMilli(previousValueAt);
    }

    public BigDecimal changeSince(String current)
    {
        return new BigDecimal(current.trim()).subtract(new BigDecimal(value.trim()));
    }

    public String report(String current)
    {
        String header = "Since checkpoint #" + version + " (" + createdAt + ")" +
                (reason == null ? "" : " — " + reason.replace('\r', ' ').replace('\n', ' '));
        String values = value + " → " + current;
        try
        {
            BigDecimal start = new BigDecimal(value.trim());
            BigDecimal change = changeSince(current);
            String sign = change.signum() > 0 ? "+" : "";
            String percent = start.signum() == 0 ? "" : ", " + sign +
                    change.multiply(BigDecimal.valueOf(100)).divide(start.abs(), 2, RoundingMode.HALF_UP) + "%";
            return header + "\n" + values + " (" + sign + change.toPlainString() + percent + ")";
        }
        catch (NumberFormatException nonNumeric)
        {
            return header + "\n" + values;
        }
    }
}

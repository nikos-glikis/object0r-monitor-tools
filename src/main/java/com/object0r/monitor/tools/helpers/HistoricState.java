package com.object0r.monitor.tools.helpers;

import com.object0r.monitor.tools.datatypes.HistoricValue;

import java.math.BigDecimal;
import java.util.Date;
import java.util.Objects;

/** One mutable row per key. A comparison baseline can be much older than the latest sample. */
final class HistoricState
{
    HistoricValue baseline;
    int checkpoint;
    long firstSeenAt;
    String lastValue, minValue, maxValue;
    Long lastObservedAt, lastChangedAt, lastIncreasedAt, lastDecreasedAt, minAt, maxAt;
    long observations, increases, decreases;

    HistoricState(long firstSeenAt)
    {
        this.firstSeenAt = firstSeenAt;
    }

    HistoricValue lastObservation()
    {
        return lastObservedAt == null ? null : new HistoricValue(lastValue, new Date(lastObservedAt));
    }

    void observe(HistoricValue sample, boolean numeric)
    {
        String value = sample.getValue();
        long time = sample.getTime().getTime();
        if (lastObservedAt != null && !Objects.equals(lastValue, value))
            lastChangedAt = time;
        if (numeric)
        {
            BigDecimal number = decimal(value);
            BigDecimal previous = decimal(lastValue);
            if (number != null && previous != null)
            {
                int direction = number.compareTo(previous);
                if (direction > 0)
                {
                    lastIncreasedAt = time;
                    increases++;
                }
                if (direction < 0)
                {
                    lastDecreasedAt = time;
                    decreases++;
                }
            }
            if (number != null && (minValue == null || number.compareTo(decimal(minValue)) < 0))
            {
                minValue = value;
                minAt = time;
            }
            if (number != null && (maxValue == null || number.compareTo(decimal(maxValue)) > 0))
            {
                maxValue = value;
                maxAt = time;
            }
        }
        lastValue = value;
        lastObservedAt = time;
        observations++;
    }

    // Legacy numeric checks accept Java double syntax. Statistics must not
    // change their decisions when a measurement isn't a decimal.
    static BigDecimal decimal(String value)
    {
        if (value == null || value.length() > 256)
            return null;
        try
        {
            return new BigDecimal(value.trim());
        }
        catch (NumberFormatException ignored)
        {
            return null;
        }
    }
}

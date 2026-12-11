package com.object0r.monitor.tools.helpers;

import com.object0r.monitor.tools.base.BaseReporter;
import com.object0r.monitor.tools.base.BaseTest;
import com.object0r.monitor.tools.datatypes.TimeInterval;

import java.util.Vector;
import java.util.concurrent.TimeUnit;

public final class InboxHeartbeatTest extends BaseTest
{
    private final String worker;

    public InboxHeartbeatTest(BaseReporter reporter, String worker)
    {
        super(reporter);
        this.worker = worker;
    }

    @Override
    public String getTestName()
    {
        return "InboxHeartbeatTest (" + worker + ")";
    }

    @Override
    protected TimeInterval getRunEvery()
    {
        return new TimeInterval(60, TimeUnit.MINUTES);
    }

    @Override
    protected String getScheduleKey()
    {
        return super.getScheduleKey() + ":" + worker;
    }

    @Override
    protected Vector<String> runTests()
    {
        errors.add("Inbox heartbeat: " + worker);
        return errors;
    }
}

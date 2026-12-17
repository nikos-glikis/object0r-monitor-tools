package com.object0r.monitor.tools.reporters;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class InboxReporterTest
{
    private final List<String> keys = new CopyOnWriteArrayList<>();
    private final List<Long> times = new CopyOnWriteArrayList<>();
    private HttpServer server;

    private InboxReporter fixture(int... statuses) throws IOException
    {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            times.add(System.nanoTime());
            keys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            int status = statuses[Math.min(keys.size(), statuses.length) - 1];
            if (status != 0)
                exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        return new InboxReporter("http://127.0.0.1:" + server.getAddress().getPort(), "alerts", "fixture");
    }

    @After
    public void stop()
    {
        if (server != null)
            server.stop(0);
    }

    @Test
    public void retriesLostResponseAndTemporaryFailureWithSameKey() throws Exception
    {
        InboxReporter reporter = fixture(0, 503, 201);
        assertTrue(reporter.report("test", "message"));
        assertEquals(3, keys.size());
        assertNotNull(keys.get(0));
        assertEquals(keys.get(0), keys.get(1));
        assertEquals(keys.get(0), keys.get(2));
        assertTrue(times.get(1) - times.get(0) >= TimeUnit.SECONDS.toNanos(5));
        assertTrue(times.get(2) - times.get(1) >= TimeUnit.SECONDS.toNanos(15));
        assertTrue(reporter.report("test", "message"));
        assertNotEquals(keys.get(0), keys.get(3));
    }

    @Test
    public void stopsAfterThreeTransientErrors() throws Exception
    {
        assertFalse(fixture(429, 408, 504, 201).report("test", "message"));
        assertEquals(3, keys.size());
    }

    @Test
    public void rejectsPermanentErrorsImmediately() throws Exception
    {
        InboxReporter reporter = fixture(401, 403, 409, 400, 201);
        for (int i = 1; i <= 4; i++)
        {
            assertFalse(reporter.report("test", "message"));
            assertEquals(i, keys.size());
        }
    }
}

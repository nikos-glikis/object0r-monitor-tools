package com.object0r.monitor.tools.reporters;

import com.sun.net.httpserver.HttpServer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class EmailReporterTest
{
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void quotedJsonIsOneArgumentAndFailedSubmissionsRemainVisible() throws Exception
    {
        Path dir = temp.getRoot().toPath();
        Path mail = dir.resolve("mail");
        Files.write(mail, Arrays.asList("#!/bin/sh", "printf '%s\\n' \"$@\" > args",
                "cat > body", "exit \"$MAIL_STATUS\""), StandardCharsets.UTF_8);
        assertTrue(mail.toFile().setExecutable(true));

        String body = "LearnworldsMetricsTests - " + String.join("", java.util.Collections.nCopies(40,
                "{\\\"dateFormat\\\":\\\"MM\\/DD\\/YYYY\\\"}")) + "\nRuns Every: 15 MINUTES";
        Files.write(dir.resolve("input"), body.getBytes(StandardCharsets.UTF_8));
        assertEquals(0, probe(dir, "0"));
        List<String> args = Files.readAllLines(dir.resolve("args"), StandardCharsets.UTF_8);
        assertEquals(Arrays.asList("-s", ("osm - " + body).substring(0, 500), "--", "test@example.org"), args);
        assertArrayEquals(body.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(dir.resolve("body")));
        Path marker = dir.resolve(EmailReporter.FAILURE_FILE);
        assertFalse(Files.exists(marker));

        assertEquals(1, probe(dir, "42"));
        byte[] failure = Files.readAllBytes(marker);
        assertTrue(new String(failure, StandardCharsets.UTF_8).contains("mail exited with status 42"));
        assertEquals(0, probe(dir, "0"));
        assertArrayEquals(failure, Files.readAllBytes(marker));
    }

    private int probe(Path dir, String status) throws Exception
    {
        return probe(dir, status, null);
    }

    @Test
    public void emailsOnlyWhenInboxRejectsTheReport() throws Exception
    {
        Path dir = temp.getRoot().toPath();
        Path mail = dir.resolve("mail");
        Files.write(mail, Arrays.asList("#!/bin/sh", "cat >> sent"), StandardCharsets.UTF_8);
        assertTrue(mail.toFile().setExecutable(true));
        String body = "Email fallback test";
        Files.write(dir.resolve("input"), body.getBytes(StandardCharsets.UTF_8));

        AtomicInteger status = new AtomicInteger(201);
        AtomicInteger requests = new AtomicInteger();
        HttpServer inbox = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        inbox.createContext("/api/alerts", request -> {
            requests.incrementAndGet();
            request.sendResponseHeaders(status.get(), -1);
            request.close();
        });
        inbox.start();
        try
        {
            String endpoint = "http://127.0.0.1:" + inbox.getAddress().getPort() + "/api/alerts";
            assertEquals(0, probe(dir, "0", endpoint));
            assertFalse(Files.exists(dir.resolve("sent")));

            status.set(503);
            assertEquals(0, probe(dir, "0", endpoint));
            assertEquals(body, new String(Files.readAllBytes(dir.resolve("sent")), StandardCharsets.UTF_8));
            assertEquals(2, requests.get());
        }
        finally
        {
            inbox.stop(0);
        }
    }

    private int probe(Path dir, String status, String endpoint) throws Exception
    {
        ProcessBuilder command = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), getClass().getName());
        command.directory(dir.toFile()).inheritIO();
        command.environment().put("PATH", dir + ":" + System.getenv("PATH"));
        command.environment().put("MAIL_STATUS", status);
        if (endpoint != null)
        {
            command.environment().put("TEST_INBOX_ENDPOINT", endpoint);
            command.environment().put("ALERT_TOKEN_TEST", "test-token");
        }
        return command.start().waitFor();
    }

    public static void main(String[] args) throws Exception
    {
        EmailReporter reporter = new EmailReporter();
        String endpoint = System.getenv("TEST_INBOX_ENDPOINT");
        if (endpoint != null)
            reporter.setInboxWithEmailFallback("test", "notices", endpoint);
        reporter.addRecipient("test@example.org");
        String body = new String(Files.readAllBytes(Paths.get("input")), StandardCharsets.UTF_8);
        System.exit(reporter.report("LearnworldsMetricsTests", body) ? 0 : 1);
    }
}

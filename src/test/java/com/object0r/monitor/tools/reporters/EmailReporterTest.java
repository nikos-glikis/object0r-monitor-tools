package com.object0r.monitor.tools.reporters;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class EmailReporterTest
{
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void cleanupReasonCannotChangeSubjectOrMatchAutoReadRules()
    {
        String subject = "osm - GrayhatSlurpTest - publicBucketsCount has not increased for 6 hours: 925612";
        String schedule = "\nRuns Every: 50 MINUTES";
        String report = "\nSince checkpoint #3 (2026-12-01T10:00:00Z) — Path Edited\n910200 → 925612 (+15412, +1.69%)";
        assertEquals(EmailReporter.formatSubject(subject + schedule, 500),
                EmailReporter.formatSubject(subject + report + schedule, 500));
    }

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
        ProcessBuilder command = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), getClass().getName());
        command.directory(dir.toFile()).inheritIO();
        command.environment().put("PATH", dir + ":" + System.getenv("PATH"));
        command.environment().put("MAIL_STATUS", status);
        return command.start().waitFor();
    }

    public static void main(String[] args) throws Exception
    {
        EmailReporter reporter = new EmailReporter();
        reporter.addRecipient("test@example.org");
        String body = new String(Files.readAllBytes(Paths.get("input")), StandardCharsets.UTF_8);
        System.exit(reporter.report("LearnworldsMetricsTests", body) ? 0 : 1);
    }
}

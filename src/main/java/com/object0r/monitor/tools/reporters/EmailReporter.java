package com.object0r.monitor.tools.reporters;

import com.object0r.monitor.tools.base.BaseReporter;
import com.object0r.toortools.os.OsHelper;
import org.apache.commons.validator.routines.EmailValidator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

public class EmailReporter extends BaseReporter
{
    public static final String FAILURE_FILE = "email-delivery-failed.txt";

    private InboxReporter inbox;
    private boolean emailOnInboxFailure;

    public void setInboxReporter(String source, String channel, String endpoint)
    {
        inbox = InboxReporter.fromEnvironment(source, channel, endpoint);
        emailOnInboxFailure = false;
    }

    public void setInboxWithEmailFallback(String source, String channel, String endpoint)
    {
        setInboxReporter(source, channel, endpoint);
        emailOnInboxFailure = true;
    }

    protected void reportToInbox(String subject, String body)
    {
        submitToInbox(subject, body);
    }

    private boolean submitToInbox(String subject, String body)
    {
        return inbox != null && inbox.report(subject, body);
    }

    @Override
    public boolean report(String subject, String body)
    {
        String mailSubject = formatSubject("osm - " + body, 500);
        if (emailOnInboxFailure)
        {
            if (submitToInbox(mailSubject, body))
                return true;
        }
        else
        {
            reportToInbox(mailSubject, body);
        }
        if (!OsHelper.isLinux() || recipients.isEmpty())
        {
            recordFailure(subject, "No local mail transport or recipients");
            return false;
        }
        boolean delivered = true;
        for (String recipient : recipients)
        {
            try
            {
                sendMail(recipient, mailSubject, body);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                recordFailure(subject, "Interrupted while submitting to " + recipient);
                return false;
            }
            catch (IOException e)
            {
                recordFailure(subject, recipient + ": " + e.getMessage());
                delivered = false;
            }
        }
        return delivered;
    }

    private void sendMail(String recipient, String subject, String body) throws IOException, InterruptedException
    {
        Path input = Files.createTempFile("monitor-mail-", ".txt");
        try
        {
            Files.write(input, body.getBytes(StandardCharsets.UTF_8));
            Process process = new ProcessBuilder("mail", "-s", subject, "--", recipient)
                    .redirectInput(input.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
            try
            {
                if (!process.waitFor(30, TimeUnit.SECONDS))
                    throw new IOException("mail submission timed out");
                if (process.exitValue() != 0)
                    throw new IOException("mail exited with status " + process.exitValue());
            }
            finally
            {
                if (process.isAlive())
                    process.destroyForcibly();
            }
        }
        finally
        {
            Files.deleteIfExists(input);
        }
    }

    private static synchronized void recordFailure(String subject, String reason)
    {
        String line = Instant.now() + " " + reason + " (" + formatSubject(subject, 500) + ")";
        System.err.println("Email alert submission failed: " + line);
        try
        {
            Files.write(Paths.get(FAILURE_FILE), (line + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        catch (IOException e)
        {
            e.printStackTrace();
        }
    }

    static String formatSubject(String subject, int maxLength)
    {
        if (subject == null)
        {
            return "";
        }
        subject = subject.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
        if (subject.length() <= maxLength)
        {
            return subject;
        }
        return subject.substring(0, maxLength);
    }

    protected boolean verifyRecipient(String recipient)
    {
        EmailValidator validator = EmailValidator.getInstance();
        return validator.isValid(recipient);
    }
}

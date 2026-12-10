package com.object0r.monitor.tools.reporters;

import java.util.Objects;

/**
 * Sends an alert to the HTTP inbox and, according to the selected mode, authenticated SMTP.
 * Configure recipients with addRecipient(). A 201 from the inbox confirms storage.
 * In SEND_TO_BOTH mode report() succeeds when both transports succeed.
 * In EMAIL_ON_INBOX_FAILURE mode it succeeds when either transport succeeds.
 *
 * The runner supplies SMTP credentials and the inbox token at startup.
 */
public final class SmtpInboxReporter extends SmtpEmailReporter
{
    public enum Mode { SEND_TO_BOTH, EMAIL_ON_INBOX_FAILURE }

    private final InboxReporter inbox;
    private final Mode mode;
    private final boolean smtpCredentialsPresent;

    public SmtpInboxReporter(String fromEmail, String fromName, String username, String password,
                             String smtpHost, String smtpPort, String requiredTlsProtocols,
                             String inboxUrl, String channel, String inboxToken, Mode mode)
    {
        super(fromEmail, fromName, username, password, smtpHost, smtpPort, requiredTlsProtocols);
        if (!inboxUrl.startsWith("https://"))
            throw new IllegalArgumentException("The alert inbox URL must use HTTPS");
        this.mode = Objects.requireNonNull(mode, "delivery mode");
        this.inbox = new InboxReporter(inboxUrl, channel, inboxToken);
        this.smtpCredentialsPresent = username != null && !username.trim().isEmpty()
                && password != null && !password.isEmpty();
    }

    @Override
    public boolean report(String subject, String body)
    {
        boolean stored = inbox.report(formatSubject(subject, body), body);
        if (stored && mode == Mode.EMAIL_ON_INBOX_FAILURE)
            return true;

        if (!smtpCredentialsPresent || recipients.isEmpty())
        {
            System.err.println("SMTP alert requires credentials and at least one recipient");
            return false;
        }
        boolean mailed = sendEmail(subject, body);
        return mailed && (stored || mode == Mode.EMAIL_ON_INBOX_FAILURE);
    }
}

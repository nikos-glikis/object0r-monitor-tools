package com.object0r.monitor.tools.reporters;

import javax.mail.*;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;
import java.io.IOException;
import java.util.Date;
import java.util.Properties;

public class SmtpEmailReporter extends EmailReporter
{
    private final String fromName;
    private final String fromEmail;
    private volatile boolean failed;
    private String bodySubjectPrefix;
    private int bodySubjectLimit = Integer.MAX_VALUE;
    private DeliveryFailureHandler failureHandler;

    @FunctionalInterface
    public interface DeliveryFailureHandler
    {
        void onFailure(Exception failure) throws IOException;
    }

    final Session session;

    public SmtpEmailReporter(String fromEmail, String fromName, String username, String password, String smtpHost, String smtpPort)
    {
        this(fromEmail, fromName, username, password, smtpHost, smtpPort, null);
    }

    public SmtpEmailReporter(String fromEmail, String fromName, String smtpHost, String smtpPort)
    {
        this(fromEmail, fromName, null, null, smtpHost, smtpPort);
    }

    /** Supplying protocols requires STARTTLS and verifies the server identity. */
    public SmtpEmailReporter(String fromEmail, String fromName, String username, String password,
                                String smtpHost, String smtpPort, String requiredTlsProtocols)
    {
        this.fromEmail = fromEmail;
        this.fromName = fromName;
        Properties props = new Properties();
        props.setProperty("mail.smtp.host", smtpHost);
        props.setProperty("mail.smtp.port", smtpPort);
        props.setProperty("mail.smtp.connectiontimeout", "10000");
        props.setProperty("mail.smtp.timeout", "20000");
        Authenticator auth = null;
        if (username != null && password != null)
        {
            props.setProperty("mail.smtp.auth", "true");
            props.setProperty("mail.smtp.starttls.enable", "true");
            auth = new Authenticator()
            {
                @Override
                protected PasswordAuthentication getPasswordAuthentication()
                {
                    return new PasswordAuthentication(username, password);
                }
            };
        }
        if (requiredTlsProtocols != null)
        {
            props.setProperty("mail.smtp.starttls.enable", "true");
            props.setProperty("mail.smtp.starttls.required", "true");
            props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            props.setProperty("mail.smtp.ssl.protocols", requiredTlsProtocols);
        }
        session = Session.getInstance(props, auth);
    }

    public void setBodySubjectPrefix(String prefix)
    {
        setBodySubjectPrefix(prefix, Integer.MAX_VALUE);
    }

    public void setBodySubjectPrefix(String prefix, int maxLength)
    {
        bodySubjectPrefix = prefix;
        bodySubjectLimit = maxLength;
    }

    public void setDeliveryFailureHandler(DeliveryFailureHandler handler)
    {
        failureHandler = handler;
    }

    protected String formatSubject(String subject, String body)
    {
        return bodySubjectPrefix == null ? subject : formatSubject(bodySubjectPrefix + body, bodySubjectLimit);
    }

    protected void onDeliveryFailure(Exception failure) throws IOException
    {
        if (failureHandler != null)
            failureHandler.onFailure(failure);
    }

    public boolean deliveryFailed()
    {
        return failed;
    }

    @Override
    public boolean report(String subject, String body)
    {
        reportToInbox(formatSubject(subject, body), body);
        return sendEmail(subject, body);
    }

    protected final boolean sendEmail(String subject, String body)
    {
        boolean delivered = true;
        for (String recipient : recipients)
        {
            try
            {
                MimeMessage message = new MimeMessage(session);
                message.addHeader("format", "flowed");
                message.addHeader("Content-Transfer-Encoding", "8bit");
                message.setFrom(new InternetAddress(fromEmail, fromName));
                message.setSubject(formatSubject(subject, body), "UTF-8");
                message.setText(body, "UTF-8");
                message.setSentDate(new Date());
                message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(recipient, false));
                Transport.send(message);
            }
            catch (Exception failure)
            {
                failed = true;
                delivered = false;
                failure.printStackTrace();
                try
                {
                    onDeliveryFailure(failure);
                }
                catch (IOException signalFailure)
                {
                    signalFailure.printStackTrace();
                }
            }
        }
        return delivered;
    }
}

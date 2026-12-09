package com.object0r.monitor.tools.reporters;

import org.junit.Test;
import javax.mail.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class SmtpEmailReporterTest
{
    public static class Capture extends Transport
    {
        static final List<String> submissions = new ArrayList<>();
        public Capture(Session session, URLName url) { super(session, url); }

        @Override
        protected boolean protocolConnect(String host, int port, String user, String password) { return true; }

        @Override
        public void sendMessage(Message message, Address[] addresses) throws MessagingException
        {
            assertEquals(1, addresses.length);
            if ("failed@example.org".equals(addresses[0].toString()))
                throw new MessagingException("Synthetic submission failure");
            submissions.add(addresses[0] + ": " + message.getSubject());
        }
    }

    private void capture(SmtpEmailReporter reporter) throws NoSuchProviderException
    {
        Capture.submissions.clear();
        reporter.session.setProvider(new Provider(Provider.Type.TRANSPORT, "smtp", Capture.class.getName(), "test", "1"));
    }

    @Test
    public void publicConstructorsKeepTheirAuthenticationAndSubjectDefaults() throws Exception
    {
        SmtpEmailReporter plain = new SmtpEmailReporter("from@example.org", "Monitor", "localhost", "25");
        assertNull(plain.session.getProperty("mail.smtp.auth"));
        assertNull(plain.session.getProperty("mail.smtp.starttls.enable"));
        SmtpEmailReporter authenticated = new SmtpEmailReporter("from@example.org", "Monitor", "login", "password", "localhost", "587");
        assertEquals("true", authenticated.session.getProperty("mail.smtp.auth"));
        assertEquals("true", authenticated.session.getProperty("mail.smtp.starttls.enable"));
        assertNull(authenticated.session.getProperty("mail.smtp.starttls.required"));
        for (SmtpEmailReporter reporter : Arrays.asList(plain, authenticated))
        {
            capture(reporter);
            reporter.addRecipient("one@example.org");
            reporter.addRecipient("two@example.org");
            assertTrue(reporter.report("original subject", "different body"));
            assertEquals(Arrays.asList("one@example.org: original subject", "two@example.org: original subject"), Capture.submissions);
            assertFalse(reporter.deliveryFailed());
        }
    }

    @Test
    public void strictTlsAndFailureHookWorkWithoutSkippingLaterRecipients() throws Exception
    {
        List<String> failures = new ArrayList<>();
        SmtpEmailReporter reporter = new SmtpEmailReporter("from@example.org", "Monitor", "login", "password", "localhost", "587", "TLSv1.2")
        {
            @Override protected String formatSubject(String subject, String body) { return body; }
            @Override protected void onDeliveryFailure(Exception e) { failures.add(e.getMessage()); }
        };
        capture(reporter);
        assertEquals("true", reporter.session.getProperty("mail.smtp.starttls.required"));
        assertEquals("true", reporter.session.getProperty("mail.smtp.ssl.checkserveridentity"));
        assertEquals("TLSv1.2", reporter.session.getProperty("mail.smtp.ssl.protocols"));
        reporter.addRecipient("failed@example.org");
        reporter.addRecipient("good@example.org");
        assertFalse(reporter.report("test", "body"));
        assertTrue(reporter.deliveryFailed());
        assertEquals(Arrays.asList("Synthetic submission failure"), failures);
        assertEquals(Arrays.asList("good@example.org: body"), Capture.submissions);
    }
}

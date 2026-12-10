package com.object0r.monitor.tools.reporters;

import com.google.gson.JsonObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class InboxReporter
{
    private final String endpoint;
    private final String channel;
    private final String token;

    private InboxReporter(String endpoint, String channel, String token)
    {
        this.endpoint = endpoint;
        this.channel = channel;
        this.token = token;
    }

    static InboxReporter fromEnvironment(String source, String channel, String endpoint)
    {
        String token = System.getenv("ALERT_TOKEN_" + source.toUpperCase(Locale.ROOT));
        return token == null || token.trim().isEmpty() ? null : new InboxReporter(endpoint, channel, token);
    }

    void report(String subject, String body)
    {
        HttpURLConnection connection = null;
        try
        {
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            JsonObject alert = new JsonObject();
            alert.addProperty("subject", subject);
            alert.addProperty("body", body);
            alert.addProperty("channel", channel);
            byte[] json = alert.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(json.length);
            try (OutputStream out = connection.getOutputStream())
            {
                out.write(json);
            }
            int status = connection.getResponseCode();
            if (status != 201)
                System.err.println("Alert inbox submission failed with HTTP " + status);
        }
        catch (Exception failure)
        {
            System.err.println("Alert inbox submission failed: " + failure.getMessage());
        }
        finally
        {
            if (connection != null)
                connection.disconnect();
        }
    }
}

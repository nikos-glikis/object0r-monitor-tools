package com.object0r.monitor.tools.reporters;

import com.google.gson.JsonObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.io.IOException;

final class InboxReporter
{
    private final String endpoint;
    private final String channel;
    private final String token;

    InboxReporter(String endpoint, String channel, String token)
    {
        this.endpoint = endpoint;
        this.channel = channel;
        this.token = token;
    }

    static InboxReporter fromEnvironment(String source, String channel, String endpoint)
    {
        String tag = source.toUpperCase(Locale.ROOT);
        String token = System.getenv("ALERT_TOKEN_" + tag);
        if (token == null || token.trim().isEmpty())
        {
            Path file = Paths.get("/etc/alert-inbox", tag + ".token");
            if (!Files.exists(file))
                file = Paths.get(System.getProperty("user.home"), ".config", "alert-inbox", tag + ".token");
            if (Files.exists(file))
            {
                try
                {
                    token = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim();
                }
                catch (IOException e)
                {
                    System.err.println("Cannot read inbox token file " + file);
                }
            }
        }
        return token == null || token.trim().isEmpty() ? null : new InboxReporter(endpoint, channel, token);
    }

    boolean report(String subject, String body)
    {
        if (token == null || token.trim().isEmpty())
        {
            System.err.println("Alert inbox token is missing");
            return false;
        }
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
            if (status == HttpURLConnection.HTTP_CREATED)
                return true;
            System.err.println("Alert inbox submission failed with HTTP " + status);
        }
        catch (Exception failure)
        {
            System.err.println("Alert inbox submission failed: " + failure.getClass().getSimpleName());
        }
        finally
        {
            if (connection != null)
                connection.disconnect();
        }
        return false;
    }
}

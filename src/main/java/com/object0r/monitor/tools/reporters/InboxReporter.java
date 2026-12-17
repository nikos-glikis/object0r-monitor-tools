package com.object0r.monitor.tools.reporters;

import com.google.gson.JsonObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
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
        JsonObject alert = new JsonObject();
        alert.addProperty("subject", subject);
        alert.addProperty("body", body);
        alert.addProperty("channel", channel);
        byte[] json = alert.toString().getBytes(StandardCharsets.UTF_8);
        String key = UUID.randomUUID().toString();
        for (int attempt = 1; attempt <= 3; attempt++)
        {
            try
            {
                int status = submit(json, key);
                if (status == HttpURLConnection.HTTP_CREATED)
                    return true;
                System.err.println("Alert inbox attempt " + attempt + " failed with HTTP " + status);
                if (status != -1 && status != 408 && status != 429 && status != 500
                        && status != 502 && status != 503 && status != 504)
                    return false;
            }
            catch (IOException failure)
            {
                System.err.println("Alert inbox attempt " + attempt + " failed: " + failure.getClass().getSimpleName());
                if (failure instanceof javax.net.ssl.SSLHandshakeException || failure instanceof java.net.MalformedURLException)
                    return false;
            }
            catch (RuntimeException failure)
            {
                System.err.println("Alert inbox submission failed: " + failure.getClass().getSimpleName());
                return false;
            }
            if (attempt == 3)
                break;
            try
            {
                Thread.sleep(attempt == 1 ? 5000 : 15000);
            }
            catch (InterruptedException interrupted)
            {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private int submit(byte[] json, String key) throws IOException
    {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        try
        {
            connection.setRequestProperty("Idempotency-Key", key);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(json.length);
            try (OutputStream out = connection.getOutputStream())
            {
                out.write(json);
            }
            return connection.getResponseCode();
        }
        finally
        {
            connection.disconnect();
        }
    }
}

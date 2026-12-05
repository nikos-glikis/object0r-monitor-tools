package com.object0r.monitor.tools.helpers;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * Credentials kept outside the repository (2026-12-05).
 * <p>
 * Shared by the monitors (grayhat-monitor, objector-server-monitor), which use this class instead of their own copies.
 * <p>
 * Lookup order: the process environment, the server's /etc/grayhat/secrets.env, then the laptop's
 * /run/user/&lt;uid&gt;/grayhat/secrets.env (tmpfs). Both files are written by Ansible from the ghw monorepo
 * (ops/secrets/deploy.yml for servers, ops/secrets/local.yml for the laptop), one {@code NAME='value'} per line.
 * Key files such as the monitor SSH key sit next to secrets.env in the same directories.
 * <p>
 * A missing value does not stop the monitor: it returns "" and logs the name, so only the tests that need it fail
 * (with their own error) instead of every test failing when Servers is loaded.
 */
public class Secrets
{
    public static String get(String name)
    {
        String value = System.getenv(name);
        if (value != null && !value.isEmpty()) {
            return value;
        }
        for (File directory : directories()) {
            value = readEnvFile(new File(directory, "secrets.env"), name);
            if (value != null) {
                return value;
            }
        }
        System.err.println("Secret " + name + " is not set (environment, /etc/grayhat/secrets.env or /run/user/<uid>/grayhat/secrets.env)");
        return "";
    }

    /** Path of a key file deployed next to secrets.env, e.g. monitor_id_rsa; the server path when none exists. */
    public static String file(String fileName)
    {
        for (File directory : directories()) {
            File candidate = new File(directory, fileName);
            if (candidate.canRead()) {
                return candidate.getPath();
            }
        }
        System.err.println("Secret file " + fileName + " is not readable in /etc/grayhat or /run/user/<uid>/grayhat");
        return directories()[0].getPath() + "/" + fileName;
    }

    private static File[] directories()
    {
        return new File[]{new File("/etc/grayhat"), new File("/run/user/" + uid() + "/grayhat")};
    }

    private static String uid()
    {
        try {
            return String.valueOf(Files.getAttribute(new File("/proc/self").toPath(), "unix:uid"));
        } catch (Exception e) {
            return "0";
        }
    }

    private static String readEnvFile(File file, String name)
    {
        if (!file.canRead()) {
            return null;
        }
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            for (String line : lines) {
                if (!line.startsWith(name + "=")) {
                    continue;
                }
                String value = line.substring(name.length() + 1).trim();
                if (value.length() >= 2 && value.startsWith("'") && value.endsWith("'")) {
                    value = value.substring(1, value.length() - 1);
                }
                return value;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }
}

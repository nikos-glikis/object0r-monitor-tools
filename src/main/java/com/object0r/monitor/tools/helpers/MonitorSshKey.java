package com.object0r.monitor.tools.helpers;

import java.io.File;
import java.nio.file.Files;

/**
 * Default SSH private key for remote monitor commands (2026-12-06).
 * <p>
 * The first readable of: {@code id_rsa} in the working directory (the old in-repo key, kept so a monitor that still
 * ships its own key behaves as before), the server's {@code /etc/grayhat/monitor_id_rsa}, then the laptop's
 * {@code /run/user/<uid>/grayhat/monitor_id_rsa} (tmpfs). Both grayhat paths are written by Ansible from the ghw
 * monorepo (ops/secrets/deploy.yml for servers, ops/secrets/local.yml for the laptop). When none is readable it
 * returns {@code id_rsa}, so the SSH error names the old path as before.
 */
public class MonitorSshKey
{
    public static String path()
    {
        String uid;
        try {
            uid = String.valueOf(Files.getAttribute(new File("/proc/self").toPath(), "unix:uid"));
        } catch (Exception e) {
            uid = "0";
        }
        String[] candidates = {"id_rsa", "/etc/grayhat/monitor_id_rsa", "/run/user/" + uid + "/grayhat/monitor_id_rsa"};
        for (String candidate : candidates) {
            if (new File(candidate).canRead()) {
                return candidate;
            }
        }
        return candidates[0];
    }
}

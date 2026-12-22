// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

// CefApp is a per-process singleton, so each scenario runs in a child JVM
// (CefAppLifecycleChild). This test JVM never initializes CEF.
class CefAppLifecycleTest {
    private static final long TIMEOUT_SECONDS = 120;

    private static ProcessBuilder child(Path home, String mode, String cachePath) throws Exception {
        String cp =
                new File(CefApp.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                        .getPath()
                + File.pathSeparator
                + new File(CefAppLifecycleChild.class.getProtectionDomain()
                                   .getCodeSource()
                                   .getLocation()
                                   .toURI())
                          .getPath();
        String java =
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        ProcessBuilder pb = new ProcessBuilder(java,
                "-Djava.library.path=" + System.getProperty("java.library.path"), "-cp", cp,
                CefAppLifecycleChild.class.getName(), mode, cachePath);
        // Keep CEF's default user data directory out of the real home.
        pb.environment().put("HOME", home.toString());
        pb.environment().put("XDG_CONFIG_HOME", home.resolve("config").toString());
        pb.redirectErrorStream(true);
        return pb;
    }

    // Runs the child to completion and returns its stdout lines.
    private static List<String> run(Process p) throws Exception {
        List<String> lines = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(
                     new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) lines.add(line);
        }
        assertTrue(p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS), "child timed out");
        return lines;
    }

    private static String find(List<String> lines, String prefix) {
        for (String l : lines)
            if (l.startsWith(prefix)) return l.substring(prefix.length());
        return "<missing> output=" + String.join("\n", lines);
    }

    @Test
    void settingsPassedAfterGetInstanceAreApplied(@TempDir Path tmp) throws Exception {
        Path cache = tmp.resolve("cache");
        Path home = tmp.resolve("home");
        home.toFile().mkdirs();
        List<String> out = run(child(home, "late-settings", cache.toString()).start());
        assertEquals("INITIALIZED", find(out, "RESULT "));
        String[] entries = cache.toFile().list();
        assertTrue(entries != null && entries.length > 0,
                "root_cache_path from getInstance(settings) was not used; home has "
                        + java.util.Arrays.toString(home.resolve("config").toFile().list()));
    }

    @Test
    void createClientThrowsWhenInitializationFails(@TempDir Path tmp) throws Exception {
        Path cache = tmp.resolve("cache");
        Path home = tmp.resolve("home");
        home.toFile().mkdirs();
        // A first process holds the root_cache_path singleton lock, so
        // CefInitialize() in the second process returns false.
        Process holder = child(home, "hold", cache.toString()).start();
        try {
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(holder.getInputStream(), StandardCharsets.UTF_8));
            String line;
            List<String> holderOut = new ArrayList<>();
            while ((line = r.readLine()) != null && !line.startsWith("READY")) holderOut.add(line);
            assertEquals("READY INITIALIZED", line, String.join("\n", holderOut));

            List<String> out = run(child(home, "init-fail", cache.toString()).start());
            assertEquals("threw state=INITIALIZATION_FAILED", find(out, "RESULT "));
        } finally {
            holder.getOutputStream().close();
            if (!holder.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) holder.destroyForcibly();
        }
    }
}

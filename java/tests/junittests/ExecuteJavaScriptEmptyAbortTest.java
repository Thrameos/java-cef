// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.handler.CefLoadHandlerAdapter;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// G162: the JNI bridge passes empty/null strings straight to CEF without
// checking. In particular CefFrame.executeJavaScript("", url, 0) reaches
// CefFrame::ExecuteJavaScript, whose CEF wrapper has DCHECK(!jsCode.empty()).
// In a Debug build that aborts the whole process; in Release it is silently
// ignored. JCEF should reject the empty call in Java (no-op) in every build.
//
// The abort kills the JVM, so the call is made in a forked child JVM and the
// parent checks whether the child survived it. The child uses whichever CEF
// libraries the harness configured (Debug or Release) via the inherited
// environment, so the same test reproduces only against the Debug libraries.
class ExecuteJavaScriptEmptyAbortTest {
    private static final String READY = "REPRO_CHILD_READY";
    private static final String DONE = "REPRO_CHILD_DONE";

    @Test
    void emptyJavaScriptDoesNotAbortProcess() throws Exception {
        Process p = forkChild(ExecuteJavaScriptEmptyAbortTest.class);
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                     new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
        }
        boolean exited = p.waitFor(120, TimeUnit.SECONDS);
        if (!exited) {
            p.destroyForcibly();
            assertTrue(false, "child JVM did not exit:\n" + out);
        }
        int exit = p.exitValue();
        String output = out.toString();

        assertTrue(output.contains(READY),
                "child never finished CEF bring-up; cannot judge the abort claim:\n" + output);
        assertTrue(output.contains(DONE) && exit == 0,
                "executeJavaScript(\"\",...) aborted the process (exit=" + exit
                        + "); DCHECK(!jsCode.empty()) reached. Output:\n" + output);
    }

    // Build and start a child JVM that runs this class's main().
    static Process forkChild(Class<?> cls) throws Exception {
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator
                + "java";
        File classes = new File(
                cls.getProtectionDomain().getCodeSource().getLocation().toURI());
        StringBuilder cp = new StringBuilder(classes.getAbsolutePath());
        File joglDir = new File(System.getProperty("user.dir"), "third_party/jogamp/jar");
        File[] jars = joglDir.listFiles((d, n) -> n.endsWith(".jar"));
        if (jars != null) {
            for (File j : jars) cp.append(File.pathSeparator).append(j.getAbsolutePath());
        }
        File cache = new File(System.getProperty("jcef.test.root_cache_path"),
                "fork-" + System.nanoTime());
        cache.mkdirs();

        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        cmd.add("-Djava.library.path=" + System.getProperty("java.library.path"));
        cmd.add("-Djcef.test.root_cache_path=" + cache.getAbsolutePath());
        cmd.add("-cp");
        cmd.add(cp.toString());
        cmd.add(cls.getName());
        return new ProcessBuilder(cmd).redirectErrorStream(true).start();
    }

    // Entry point for the forked child JVM.
    public static void main(String[] args) throws Exception {
        if (!CefApp.startup(new String[0])) {
            System.out.println("STARTUP_FAILED");
            Runtime.getRuntime().halt(3);
        }
        CefSettings settings = new CefSettings();
        settings.windowless_rendering_enabled = true;
        settings.root_cache_path = System.getProperty("jcef.test.root_cache_path");
        CefApp app = CefApp.getInstance(settings);
        CefClient client = app.createClient();
        CountDownLatch loaded = new CountDownLatch(1);
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadingStateChange(
                    CefBrowser b, boolean isLoading, boolean canGoBack, boolean canGoForward) {
                if (!isLoading) loaded.countDown();
            }
        });
        CefBrowser browser = client.createBrowser("about:blank", true, false);
        browser.createImmediately();
        if (!loaded.await(60, TimeUnit.SECONDS)) {
            System.out.println("LOAD_TIMEOUT");
            Runtime.getRuntime().halt(4);
        }
        System.out.println(READY);
        System.out.flush();

        // The call under test: aborts in a Debug build.
        browser.getMainFrame().executeJavaScript("", "", 0);

        Thread.sleep(1500);
        System.out.println(DONE);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}

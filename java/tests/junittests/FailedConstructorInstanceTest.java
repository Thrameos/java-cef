// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

// G149: CefApp's constructor runs native pre-initialization inside a
// try/catch(Exception) that only prints the stack trace. When that step fails
// (e.g. on Linux when the native library was never loaded because
// CefApp.startup() was not called), the exception is swallowed: getInstance()
// returns a fully-constructed but unusable CefApp (appHandler_ already pointing
// at the broken object) instead of throwing. Callers get no signal of failure.
//
// Run in a child JVM that deliberately skips CefApp.startup(). The bug is
// present if getInstance() returns normally ("GOT_INSTANCE_NO_THROW"); a fixed
// version surfaces the failure as a thrown error.
@DisabledOnOs(OS.WINDOWS) // getInstance() loads libjcef itself there, without startup().
class FailedConstructorInstanceTest {
    @Test
    void getInstanceWithoutStartupSignalsFailure() throws Exception {
        Process p = forkChild(FailedConstructorInstanceTest.class);
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                     new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
        }
        if (!p.waitFor(90, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            assertTrue(false, "child JVM did not exit:\n" + out);
        }
        String output = out.toString();
        assertTrue(!output.contains("GOT_INSTANCE_NO_THROW"),
                "getInstance() returned an unusable CefApp without throwing after native "
                        + "pre-initialization failed. Output:\n" + output);
    }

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
        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        cmd.add("-Djava.library.path=" + System.getProperty("java.library.path"));
        cmd.add("-cp");
        cmd.add(cp.toString());
        cmd.add(cls.getName());
        // Note: LD_PRELOAD/LD_LIBRARY_PATH are inherited; libjcef is only loaded by
        // CefApp.startup(), which this child intentionally does not call.
        return new ProcessBuilder(cmd).redirectErrorStream(true).start();
    }

    public static void main(String[] args) throws Exception {
        // Deliberately NOT calling CefApp.startup().
        try {
            CefApp app = CefApp.getInstance(new String[0]);
            System.out.println("GOT_INSTANCE_NO_THROW instance=" + (app != null));
        } catch (Throwable t) {
            System.out.println("THREW:" + t.getClass().getName() + ":" + t.getMessage());
        }
        Runtime.getRuntime().halt(0);
    }
}

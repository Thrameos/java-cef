// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefSettings;
import org.cef.callback.CefAuthCallback;
import org.cef.callback.CefNativeAdapter;
import org.cef.callback.CefURLRequestClient;
import org.cef.network.CefRequest;
import org.cef.network.CefURLRequest;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

// cancel() must take effect while other threads use the same CefURLRequest.
class CefURLRequestThreadsTest {
    @Test
    void cancelWhilePolling() throws Exception {
        assertTrue(runChild("poll").contains("RESULT lost=0;"), "A call to cancel() was lost");
    }

    // Control: no other thread uses the request.
    @Test
    void cancelWithoutPolling() throws Exception {
        assertTrue(runChild("control").contains("RESULT lost=0;"), "A call to cancel() was lost");
    }

    // Runs |mode| in a child JVM, which ends by itself, and returns its output.
    private static String runChild(String mode) throws Exception {
        Path dir = Files.createTempDirectory("jcef");
        try {
            return runChild(dir, mode);
        } finally {
            delete(dir);
        }
    }

    private static String runChild(Path dir, String mode) throws Exception {
        File output = dir.resolve("output.txt").toFile();
        Process child = startChild(dir, mode, output);
        try {
            if (!child.waitFor(60, TimeUnit.SECONDS))
                System.out.println("Child did not exit");
            else
                System.out.println("exit code " + child.exitValue());
            File crash = dir.resolve("hs_err.log").toFile();
            if (crash.exists()) {
                // The start of the file has the crash location and stacks.
                String text = new String(Files.readAllBytes(crash.toPath()));
                System.out.println(text.split("siginfo:")[0]);
            }
            return read(output);
        } finally {
            child.destroyForcibly();
        }
    }

    // CEF helper processes can still write to |dir| for a moment.
    private static void delete(Path dir) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!deleteTree(dir.toFile()) && System.nanoTime() < deadline) Thread.sleep(50);
    }

    private static boolean deleteTree(File file) {
        File[] children = Files.isSymbolicLink(file.toPath()) ? null : file.listFiles();
        if (children != null)
            for (File child : children) deleteTree(child);
        return file.delete();
    }

    private static Process startChild(Path dir, String mode, File output) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
                "-Djava.library.path=" + System.getProperty("java.library.path"),
                "-XX:ErrorFile=" + dir.resolve("hs_err.log"), "-cp",
                location(CefApp.class) + File.pathSeparator + location(Child.class),
                Child.class.getName(), mode, dir.resolve("cache").toString());
        // Use a file, not a pipe: CEF helper processes inherit the stream.
        return builder.redirectErrorStream(true).redirectOutput(output).start();
    }

    private static String location(Class<?> cls) throws Exception {
        return new File(cls.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
    }

    private static String read(File output) throws Exception {
        String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
        System.out.println(text);
        return text;
    }

    // Child process entry point. CefApp is a per-process singleton, so each
    // scenario needs its own JVM.
    public static class Child {
        public static void main(String[] args) throws Exception {
            startWatchdog();
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.root_cache_path = args[1];
            CefApp.getInstance(settings);
            run(args[0]);
        }

        private static void run(String mode) throws Exception {
            CefApp.getInstance().createClient();
            int lost = 0;
            // Connections to this socket succeed, but nothing ever answers.
            try (ServerSocket server =
                            new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
                CefRequest request = CefRequest.create();
                request.setURL("http://127.0.0.1:" + server.getLocalPort() + "/");
                for (int i = 0; i < 20; i++) {
                    if (!cancel(request, mode.equals("poll") ? 4 : 0)) lost++;
                }
            }
            finish("lost=" + lost + ";");
        }

        // Cancels a new request while |pollers| threads ask for its status.
        // Returns whether that ended the request.
        private static boolean cancel(CefRequest request, int pollers) throws Exception {
            Client client = new Client();
            CefURLRequest urlRequest = CefURLRequest.create(request, client);
            CountDownLatch polling = new CountDownLatch(pollers);
            AtomicBoolean stop = new AtomicBoolean();
            Thread[] threads = new Thread[pollers];
            for (int i = 0; i < pollers; i++) {
                threads[i] = new Thread(() -> {
                    while (!stop.get()) {
                        urlRequest.getRequestStatus();
                        polling.countDown();
                    }
                });
                threads[i].start();
            }
            polling.await();
            urlRequest.cancel();
            boolean canceled = client.completed_.await(1, TimeUnit.SECONDS);
            stop.set(true);
            for (Thread thread : threads) thread.join();
            if (!canceled) {
                // The request is still pending and can be canceled.
                System.out.println("status after cancel(): " + urlRequest.getRequestStatus());
                urlRequest.cancel();
                client.completed_.await();
                System.out.println(
                        "status after second cancel(): " + urlRequest.getRequestStatus());
            }
            return canceled;
        }

        private static class Client extends CefNativeAdapter implements CefURLRequestClient {
            final CountDownLatch completed_ = new CountDownLatch(1);

            @Override
            public void onRequestComplete(CefURLRequest request) {
                completed_.countDown();
            }

            @Override
            public void onUploadProgress(CefURLRequest request, int current, int total) {}

            @Override
            public void onDownloadProgress(CefURLRequest request, int current, int total) {}

            @Override
            public void onDownloadData(CefURLRequest request, byte[] data, int dataLength) {}

            @Override
            public boolean getAuthCredentials(boolean isProxy, String host, int port, String realm,
                    String scheme, CefAuthCallback callback) {
                return false;
            }
        }

        private static void finish(String result) {
            System.out.println("RESULT " + result);
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }

        // Ends a child that hangs, after showing which locks its threads hold.
        private static void startWatchdog() {
            Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep(20000);
                } catch (InterruptedException e) {
                    return;
                }
                System.out.println("HANG state=" + CefApp.getState());
                ThreadMXBean threads = ManagementFactory.getThreadMXBean();
                System.out.println(
                        "deadlocked=" + Arrays.toString(threads.findDeadlockedThreads()));
                for (ThreadInfo info : threads.dumpAllThreads(true, true)) print(info);
                System.out.flush();
                Runtime.getRuntime().halt(3);
            }, "watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
        }

        private static void print(ThreadInfo info) {
            StringBuilder text = new StringBuilder();
            text.append('"').append(info.getThreadName()).append("\" id=");
            text.append(info.getThreadId()).append(' ').append(info.getThreadState());
            if (info.getLockName() != null) {
                text.append(" waiting for ").append(info.getLockName());
                text.append(" held by \"").append(info.getLockOwnerName()).append('"');
            }
            StackTraceElement[] stack = info.getStackTrace();
            for (int i = 0; i < stack.length; i++) {
                text.append("\n    at ").append(stack[i]);
                for (MonitorInfo monitor : info.getLockedMonitors())
                    if (monitor.getLockedStackDepth() == i)
                        text.append("\n    - locked ").append(monitor);
            }
            // Leave out JVM and AWT service threads.
            if (info.getThreadId() == Thread.currentThread().getId()) return;
            if (text.indexOf("org.cef.") >= 0 || text.indexOf("junittests") >= 0
                    || info.getThreadName().startsWith("AWT-EventQueue"))
                System.out.println(text);
        }
    }
}

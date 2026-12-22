// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.callback.CefQueryCallback;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// A router that is created before the first client must not lose its handler
// silently. Each case needs its own JVM because CEF starts once per process.
class EarlyMessageRouterTest {
    private static final String URL = "https://jcef.test/early-router.html";

    @Test
    void routerAndHandlerBeforeClient() throws Exception {
        assertAnswered("early");
    }

    @Test
    void handlerAddedAfterClient() throws Exception {
        assertAnswered("late-handler");
    }

    @Test
    void routerAndHandlerAfterClient() throws Exception {
        assertAnswered("late");
    }

    private static void assertAnswered(String mode) throws Exception {
        String output = runChild(mode);
        // Refusing to create the router is fine too, because the caller notices.
        assertTrue(output.contains("RESULT answer") || output.contains("RESULT refused"),
                "The page got no answer, see the output of the child JVM");
    }

    // Runs |mode| in a child JVM and returns its output.
    private static String runChild(String mode) throws Exception {
        Path dir = Files.createTempDirectory("jcef");
        // Use a file, not a pipe: CEF helper processes inherit the stream.
        File output = dir.resolve("output.txt").toFile();
        ProcessBuilder builder = new ProcessBuilder(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
                "-Djava.library.path=" + System.getProperty("java.library.path"),
                "-XX:ErrorFile=" + dir.resolve("hs_err.log"), "-cp",
                location(CefApp.class) + File.pathSeparator + location(Child.class)
                        + File.pathSeparator + location(Assertions.class),
                Child.class.getName(), mode, dir.resolve("cache").toString());
        Process child = builder.redirectErrorStream(true).redirectOutput(output).start();
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS), "The child JVM did not exit");
            String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
            System.out.println("mode " + mode + " exit code " + child.exitValue() + "\n" + text);
            return text;
        } finally {
            child.destroyForcibly();
            delete(dir);
        }
    }

    private static String location(Class<?> cls) throws Exception {
        return new File(cls.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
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

    // Child process entry point.
    public static class Child {
        public static void main(String[] args) {
            try {
                finish(run(args[0], args[1]));
            } catch (Throwable error) {
                error.printStackTrace(System.out);
                finish("error");
            }
        }

        private static String run(String mode, String cachePath) throws Exception {
            if (!CefApp.startup(new String[0])) throw new IllegalStateException("startup failed");
            CefSettings settings = new CefSettings();
            settings.root_cache_path = cachePath;
            CefApp app = CefApp.getInstance(settings);
            ReplyHandler handler = new ReplyHandler("answer");
            CefMessageRouter router = null;
            if (!mode.equals("late")) {
                try {
                    router = mode.equals("early") ? CefMessageRouter.create(handler)
                                                  : CefMessageRouter.create();
                } catch (IllegalStateException e) {
                    return "refused";
                }
                if (router == null) return "refused";
            }
            // Keeps CEF running, and starts it.
            app.createClient();
            if (mode.equals("late")) router = CefMessageRouter.create(handler);
            if (mode.equals("late-handler")) assertTrue(router.addHandler(handler, true));

            Page page = Page.create();
            page.client().addMessageRouter(router);
            page.open(URL);
            return page.ask("cefQuery", "request");
        }

        private static void finish(String result) {
            System.out.println("RESULT " + result);
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }
    }

    private static final class ReplyHandler extends CefMessageRouterHandlerAdapter {
        private final String reply_;

        ReplyHandler(String reply) {
            reply_ = reply;
        }

        @Override
        public boolean onQuery(CefBrowser browser, CefFrame frame, long queryId, String request,
                boolean persistent, CefQueryCallback callback) {
            callback.success(reply_);
            return true;
        }
    }

    // A window with one browser. Scripts report their result through the title.
    private static final class Page extends TestFrame {
        private final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> loads_ = new LinkedBlockingQueue<>();
        private final CountDownLatch closed_ = new CountDownLatch(1);
        private int evaluations_ = 0;

        static Page create() throws Exception {
            AtomicReference<Page> page = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> page.set(new Page()));
            return page.get();
        }

        @Override
        protected void setupTest() {
            addResource(URL, "<html></html>", "text/html");
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
        }

        CefClient client() {
            return client_;
        }

        void open(String url) throws Exception {
            SwingUtilities.invokeAndWait(() -> createBrowser(url));
            awaitItem(loads_, url);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loads_.add(frame.getURL());
        }

        // Returns the value of |expression|, or of the promise it returns.
        String evaluate(String expression) throws Exception {
            String tag = "result" + ++evaluations_ + "=";
            browser_.executeJavaScript("(async()=>" + expression + ")().then(v=>document.title='"
                            + tag + "'+v,e=>document.title='" + tag + "error '+e)",
                    "", 0);
            return awaitItem(titles_, tag).substring(tag.length());
        }

        // Sends |request| to |function| and returns the answer.
        String ask(String function, String request) throws Exception {
            return evaluate("new Promise((ok,bad)=>window." + function + "({request:'" + request
                    + "',onSuccess:ok,onFailure:code=>bad(code)}))");
        }

        // Returns the next item that starts with |prefix|.
        private static String awaitItem(BlockingQueue<String> queue, String prefix)
                throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (true) {
                String item = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                assertNotNull(item, "Timed out waiting for " + prefix);
                if (item.startsWith(prefix)) return item;
            }
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed_.countDown();
        }

        void close() throws Exception {
            SwingUtilities.invokeAndWait(this::terminateTest);
            assertTrue(closed_.await(10, TimeUnit.SECONDS), "The browser did not close");
            // The client finishes its cleanup on this thread, after the close event.
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }
}

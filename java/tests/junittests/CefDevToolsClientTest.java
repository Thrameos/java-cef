// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefDevToolsClient;
import org.cef.browser.CefDevToolsClient.DevToolsException;
import org.cef.browser.CefFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test CefDevToolsClient against a loaded browser.
@ExtendWith(TestSetupExtension.class)
class CefDevToolsClientTest {
    private static final String URL = "https://devtools.test/page.html";
    // A method whose result never arrives.
    private static final String NEVER_SETTLES =
            "{\"expression\":\"new Promise(()=>{})\",\"awaitPromise\":true}";

    private static final class DevToolsFrame extends TestFrame {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        DevToolsFrame() {
            addResource(URL, "<html><body>devtools</body></html>", "text/html");
            createBrowser(URL, true /* useOSR */);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loaded.complete(null);
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        void closeAndWait() throws Exception {
            if (closed.isDone()) return;
            SwingUtilities.invokeAndWait(this::terminateTest);
            closed.get(10, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private interface FrameTest {
        void run(DevToolsFrame frame) throws Exception;
    }

    private static void withLoadedFrame(FrameTest test) throws Exception {
        AtomicReference<DevToolsFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DevToolsFrame()));
        try {
            frame.get().loaded.get(10, TimeUnit.SECONDS);
            test.run(frame.get());
        } finally {
            frame.get().closeAndWait();
        }
    }

    private static void assertClosedFailure(CompletableFuture<String> result) {
        ExecutionException e =
                assertThrows(ExecutionException.class, () -> result.get(10, TimeUnit.SECONDS));
        assertTrue(e.getCause() instanceof DevToolsException, e.toString());
    }

    @Test
    void closeFailsPendingMethods() throws Exception {
        withLoadedFrame(frame -> {
            CefDevToolsClient client = frame.browser_.getDevToolsClient();
            CompletableFuture<String> result;
            try {
                result = client.executeDevToolsMethod("Runtime.evaluate", NEVER_SETTLES);
            } finally {
                client.close();
            }
            assertClosedFailure(result);
        });
    }

    @Test
    void browserCloseFailsPendingMethods() throws Exception {
        withLoadedFrame(frame -> {
            CompletableFuture<String> result =
                    frame.browser_.getDevToolsClient().executeDevToolsMethod(
                            "Runtime.evaluate", NEVER_SETTLES);
            frame.closeAndWait();
            assertClosedFailure(result);
        });
    }
}

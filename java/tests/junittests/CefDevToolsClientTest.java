// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import java.util.regex.Pattern;

import javax.swing.SwingUtilities;

// Test CefDevToolsClient against a loaded browser.
@ExtendWith(TestSetupExtension.class)
class CefDevToolsClientTest {
    private static final String URL = "https://devtools.test/page.html";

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
            SwingUtilities.invokeAndWait(this::terminateTest);
            closed.get(10, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private interface BrowserTest {
        void run(CefBrowser browser) throws Exception;
    }

    private static void withLoadedBrowser(BrowserTest test) throws Exception {
        AtomicReference<DevToolsFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DevToolsFrame()));
        try {
            frame.get().loaded.get(10, TimeUnit.SECONDS);
            test.run(frame.get().browser_);
        } finally {
            frame.get().closeAndWait();
        }
    }

    @Test
    void executeMethodReturnsResult() throws Exception {
        withLoadedBrowser(browser -> {
            try (CefDevToolsClient client = browser.getDevToolsClient()) {
                String result = client.executeDevToolsMethod("Runtime.evaluate",
                                              "{\"expression\":\"6*7\",\"returnByValue\":true}")
                                        .get(10, TimeUnit.SECONDS);
                assertTrue(
                        Pattern.compile("\"value\"\\s*:\\s*42\\b").matcher(result).find(), result);
            }
        });
    }

    @Test
    void failedMethodCompletesExceptionally() throws Exception {
        withLoadedBrowser(browser -> {
            try (CefDevToolsClient client = browser.getDevToolsClient()) {
                CompletableFuture<String> result = client.executeDevToolsMethod("No.suchMethod");
                ExecutionException e = assertThrows(
                        ExecutionException.class, () -> result.get(10, TimeUnit.SECONDS));
                assertTrue(e.getCause() instanceof DevToolsException, e.toString());
                // The DevTools host reported the error.
                assertNotNull(((DevToolsException) e.getCause()).getJson());
            }
        });
    }

    @Test
    void closedClientIsReplaced() throws Exception {
        withLoadedBrowser(browser -> {
            CefDevToolsClient client = browser.getDevToolsClient();
            try {
                assertFalse(client.isClosed());
                assertSame(client, browser.getDevToolsClient());
            } finally {
                client.close();
            }
            assertTrue(client.isClosed());
            ExecutionException e = assertThrows(ExecutionException.class,
                    () -> client.executeDevToolsMethod("Runtime.enable").get(10, TimeUnit.SECONDS));
            assertTrue(e.getCause() instanceof DevToolsException, e.toString());

            try (CefDevToolsClient replacement = browser.getDevToolsClient()) {
                assertNotSame(client, replacement);
                assertFalse(replacement.isClosed());
            }
        });
    }
}

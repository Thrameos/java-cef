// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefDevToolsClient;
import org.cef.browser.CefRequestContext;
import org.cef.handler.CefRequestContextHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// A DevTools client must work, no matter how early getDevToolsClient() returns it.
@ExtendWith(TestSetupExtension.class)
class DevToolsClientEarlyTest {
    private static final String TEST_URL = "https://devtools-early.test/";

    private static class DevToolsFrame extends TestFrame {
        final CountDownLatch created_ = new CountDownLatch(1);

        DevToolsFrame() {
            addResource(TEST_URL, "<html><body>Test</body></html>", "text/html");
            // CEF creates the browser later if it has to load a request context first.
            browser_ = client_.createBrowser(TEST_URL, true /* useOSR */, false,
                    CefRequestContext.createContext(new CefRequestContextHandlerAdapter() {}));
            getContentPane().add(browser_.getUIComponent(), BorderLayout.CENTER);
            setSize(800, 600);
            setVisible(true);
        }

        @Override
        public void onAfterCreated(CefBrowser browser) {
            super.onAfterCreated(browser);
            created_.countDown();
        }
    }

    @Test
    void clientFromBeforeOnAfterCreated() throws Exception {
        runMethod(false);
    }

    // Control: ask for the client after the browser was created.
    @Test
    void clientFromAfterOnAfterCreated() throws Exception {
        runMethod(true);
    }

    private static void runMethod(boolean waitFirst) throws Exception {
        AtomicReference<DevToolsFrame> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(new DevToolsFrame()));
        DevToolsFrame frame = ref.get();
        try {
            if (waitFirst) assertTrue(frame.created_.await(10, TimeUnit.SECONDS), "not created");
            CefDevToolsClient client = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (client == null && System.nanoTime() < deadline)
                client = frame.browser_.getDevToolsClient();
            assertNotNull(client, "no DevTools client");
            System.out.println("client returned before onAfterCreated: "
                    + (frame.created_.getCount() != 0) + ", closed: " + client.isClosed());
            assertTrue(frame.created_.await(10, TimeUnit.SECONDS), "not created");
            client.executeDevToolsMethod("Browser.getVersion").get(10, TimeUnit.SECONDS);
        } finally {
            frame.created_.await(10, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(frame::terminateTest);
            frame.awaitCompletion();
        }
    }
}

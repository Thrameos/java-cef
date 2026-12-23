// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridLayout;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

// Test that a windowed browser survives a move to another container.
@EnabledOnOs(OS.WINDOWS)
@ExtendWith(TestSetupExtension.class)
@Tag("windowed-input")
class WindowedReparentTest {
    private static final String URL = "https://jcef.test/reparent.html";

    private static final class Frame extends TestFrame implements AutoCloseable {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> alive = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        final CountDownLatch blocked = new CountDownLatch(1);
        final JPanel left = new JPanel(new BorderLayout());
        final JPanel right = new JPanel(new BorderLayout());

        void open() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (title.equals("ALIVE")) alive.complete(null);
                    if (title.equals("BLOCK") || title.startsWith("BUSY")) {
                        // This is the CEF UI thread. Keep it busy.
                        blocked.countDown();
                        try {
                            Thread.sleep(title.equals("BLOCK") ? 3000 : 100);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            });
            addResource(URL, "<html><body></body></html>", "text/html");
            browser_ = client_.createBrowser(URL, false, false);
            setLayout(new GridLayout(1, 2));
            add(left);
            add(right);
            left.add(browser_.getUIComponent(), BorderLayout.CENTER);
            setSize(900, 450);
            setLocation(100, 100);
            setVisible(true);
        }

        @Override
        public void onLoadingStateChange(
                CefBrowser browser, boolean isLoading, boolean canGoBack, boolean canGoForward) {
            if (!isLoading) loaded.complete(null);
        }

        void moveBrowser() {
            Component component = browser_.getUIComponent();
            left.remove(component);
            right.add(component, BorderLayout.CENTER);
            revalidate();
            repaint();
        }

        void script(String code) {
            browser_.executeJavaScript(code, URL, 0);
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        @Override
        public void close() throws Exception {
            try {
                if (!closed.isDone()) {
                    SwingUtilities.invokeAndWait(this::terminateTest);
                    closed.get(10, TimeUnit.SECONDS);
                }
            } finally {
                SwingUtilities.invokeAndWait(this::dispose);
            }
        }
    }

    private static void moveBrowser(boolean busy) throws Exception {
        AtomicReference<Frame> created = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Frame frame = new Frame();
            frame.open();
            created.set(frame);
        });
        Frame frame = created.get();
        frame.loaded.get(10, TimeUnit.SECONDS);
        Thread.sleep(1000);

        if (busy) {
            // More title changes wait for the UI thread while it handles the first one.
            frame.script("document.title='BLOCK';"
                    + "for (let i = 1; i <= 10; i++)"
                    + "  setTimeout(() => document.title = 'BUSY' + i, 100 * i);");
            assertTrue(frame.blocked.await(10, TimeUnit.SECONDS), "UI thread not blocked");
            Thread.sleep(1500);
        }
        SwingUtilities.invokeAndWait(frame::moveBrowser);

        // Give CEF time to run the queued work and to close the browser if it lost its window.
        try {
            frame.closed.get(8, TimeUnit.SECONDS);
        } catch (TimeoutException stillOpen) {
            // Expected.
        }
        assertFalse(frame.closed.isDone(), "the browser was destroyed by the move");
        frame.script("document.title='ALIVE';");
        frame.alive.get(10, TimeUnit.SECONDS);
        frame.close();
    }

    // Control.
    @Test
    void browserSurvivesMoveWhenIdle() throws Exception {
        moveBrowser(false);
    }

    @Test
    void browserSurvivesMoveWhenUiThreadIsBusy() throws Exception {
        moveBrowser(true);
    }
}

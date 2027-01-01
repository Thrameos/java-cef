// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefBrowserSettings;
import org.cef.browser.CefBrowser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

// Test the colors of a screenshot of an off-screen browser, with and without shared textures.
@EnabledOnOs(OS.WINDOWS)
@ExtendWith(TestSetupExtension.class)
class OsrSharedTextureScreenshotTest {
    private static final String URL = "https://jcef.test/red.html";

    private static final class Frame extends TestFrame implements AutoCloseable {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        final AtomicInteger acceleratedPaints = new AtomicInteger();

        void open(boolean sharedTexture) {
            addResource(URL, "<html><body style='background:#ff0000'></body></html>", "text/html");
            CefBrowserSettings settings = new CefBrowserSettings();
            settings.shared_texture_enabled = sharedTexture;
            browser_ = client_.createBrowser(URL, true, false, null, settings);
            countAcceleratedPaints();
            getContentPane().add(browser_.getUIComponent(), BorderLayout.CENTER);
            pack();
            setSize(400, 300);
            setVisible(true);
        }

        // The method is public, but its class is not visible to tests.
        private void countAcceleratedPaints() {
            try {
                Method method = browser_.getClass().getMethod(
                        "addOnAcceleratedPaintListener", Consumer.class);
                method.setAccessible(true);
                Consumer<Object> count = event -> acceleratedPaints.incrementAndGet();
                method.invoke(browser_, count);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        public void onLoadingStateChange(
                CefBrowser browser, boolean isLoading, boolean canGoBack, boolean canGoForward) {
            if (!isLoading && loaded != null) loaded.complete(null);
        }

        String centerColor() throws Exception {
            BufferedImage image = browser_.createScreenshot(true).get(10, TimeUnit.SECONDS);
            return String.format(
                    "%06x", image.getRGB(image.getWidth() / 2, image.getHeight() / 2) & 0xffffff);
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        @Override
        public void close() throws Exception {
            try {
                SwingUtilities.invokeAndWait(this::terminateTest);
                closed.get(10, TimeUnit.SECONDS);
            } finally {
                SwingUtilities.invokeAndWait(this::dispose);
            }
        }
    }

    private static void screenshotOfRedPage(boolean sharedTexture) throws Exception {
        AtomicReference<Frame> created = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Frame frame = new Frame();
            frame.open(sharedTexture);
            created.set(frame);
        });
        try (Frame frame = created.get()) {
            frame.loaded.get(10, TimeUnit.SECONDS);
            Thread.sleep(2000);
            if (sharedTexture) {
                assertTrue(frame.acceleratedPaints.get() > 0, "no shared texture was painted");
            }
            assertEquals("ff0000", frame.centerColor());
        }
    }

    // Control.
    @Test
    void screenshotColorWithoutSharedTexture() throws Exception {
        screenshotOfRedPage(false);
    }

    @Test
    void screenshotColorWithSharedTexture() throws Exception {
        screenshotOfRedPage(true);
    }
}

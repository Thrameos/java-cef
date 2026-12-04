// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefPrintDialogCallback;
import org.cef.handler.CefPrintHandlerAdapter;
import org.cef.misc.CefPrintSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test the CefPrintHandler callbacks for printing a page. CEF only uses
// CefPrintHandler on Linux.
@ExtendWith(TestSetupExtension.class)
@EnabledOnOs(OS.LINUX)
class PrintHandlerTest {
    private static final String URL = "https://print.test/page.html";
    private static final long TIMEOUT_SECONDS = 30;

    private static class PrintFrame extends TestFrame {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        PrintFrame(CefPrintHandlerAdapter handler) {
            client_.addPrintHandler(handler);
            addResource(URL, "<html><body><p>Print me</p></body></html>", "text/html");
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
            closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private static PrintFrame open(CefPrintHandlerAdapter handler) throws Exception {
        AtomicReference<PrintFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new PrintFrame(handler)));
        frame.get().loaded.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return frame.get();
    }

    // CEF only shows the print dialog if the default settings describe a
    // printer, so the handler provides them.
    private static void populate(CefPrintSettings settings) {
        settings.setDeviceName("JCEF Test Printer");
        settings.setDPI(300);
        settings.setOrientation(false);
        settings.setCopies(1);
        settings.setCollate(false);
        settings.setColorModel(CefPrintSettings.ColorModel.COLOR_MODEL_COLOR);
        settings.setDuplexMode(CefPrintSettings.DuplexMode.DUPLEX_MODE_SIMPLEX);
        // US Letter at 300 DPI with quarter inch margins.
        settings.setPrinterPrintableArea(new Dimension(2550, 3300),
                new Rectangle(75, 75, 2400, 3150), false /* landscape_needs_flip */);
    }

    // Records the print callbacks. On Linux, CEF asks the handler for the
    // default settings and then shows the print dialog through the handler,
    // which cancels it.
    private static final class RecordingHandler extends CefPrintHandlerAdapter {
        final BlockingQueue<String> events = new LinkedBlockingQueue<>();

        @Override
        public void onPrintStart(CefBrowser browser) {
            events.add("start");
        }

        @Override
        public void onPrintSettings(
                CefBrowser browser, CefPrintSettings settings, boolean getDefaults) {
            events.add("settings:" + getDefaults + ":" + settings.isValid() + ":"
                    + settings.isReadOnly());
            populate(settings);
            events.add("populated:" + settings.getDeviceName() + ":" + settings.getDPI() + ":"
                    + settings.isLandscape() + ":" + settings.getCopies() + ":"
                    + settings.willCollate() + ":" + settings.getColorModel() + ":"
                    + settings.getDuplexMode());
        }

        @Override
        public boolean onPrintDialog(
                CefBrowser browser, boolean hasSelection, CefPrintDialogCallback callback) {
            events.add("dialog:" + hasSelection);
            callback.cancel();
            return true;
        }

        @Override
        public void onPrintReset(CefBrowser browser) {
            events.add("reset");
        }

        String next() throws Exception {
            String event = events.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(event, "timed out waiting for a print callback");
            return event;
        }
    }

    // Prints the page and checks the callbacks up to the print dialog.
    private static void startPrint(
            PrintFrame frame, RecordingHandler handler, boolean fromJavaScript) throws Exception {
        if (fromJavaScript) {
            frame.browser_.executeJavaScript("window.print();", URL, 0);
        } else {
            frame.browser_.print();
        }
        assertEquals("start", handler.next());
        assertEquals("settings:true:true:false", handler.next());
        assertEquals("populated:JCEF Test Printer:300:false:1:false:COLOR_MODEL_COLOR"
                        + ":DUPLEX_MODE_SIMPLEX",
                handler.next());
        assertEquals("dialog:false", handler.next());
    }

    private static void printAndCancel(boolean fromJavaScript) throws Exception {
        RecordingHandler handler = new RecordingHandler();
        PrintFrame frame = open(handler);
        try {
            startPrint(frame, handler, fromJavaScript);
            assertEquals("reset", handler.next());
        } finally {
            frame.closeAndWait();
        }
    }

    @Test
    void printDialogCanceled() throws Exception {
        printAndCancel(false);
    }

    @Test
    void windowPrintDialogCanceled() throws Exception {
        printAndCancel(true);
    }
}

// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefJSDialogCallback;
import org.cef.handler.CefJSDialogHandlerAdapter;
import org.cef.misc.BoolRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.ref.WeakReference;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Garbage collection of the callback of an old JavaScript dialog must not report
// that the current dialog was closed.
@ExtendWith(TestSetupExtension.class)
class JSDialogCollectedCallbackTest {
    private static final String FIRST_URL = "https://js-dialog-first.test/";
    private static final String SECOND_URL = "https://js-dialog-second.test/";

    private static class DialogFrame extends TestFrame {
        final BlockingQueue<CefJSDialogCallback> dialogs_ = new LinkedBlockingQueue<>();
        final CountDownLatch closed_ = new CountDownLatch(1);

        DialogFrame() {
            client_.addJSDialogHandler(new CefJSDialogHandlerAdapter() {
                @Override
                public boolean onJSDialog(CefBrowser browser, String origin_url, JSDialogType type,
                        String message_text, String default_prompt_text,
                        CefJSDialogCallback callback, BoolRef suppress_message) {
                    System.out.println("onJSDialog " + message_text);
                    dialogs_.add(callback);
                    return true;
                }

                @Override
                public void onResetDialogState(CefBrowser browser) {
                    System.out.println("onResetDialogState");
                }

                @Override
                public void onDialogClosed(CefBrowser browser) {
                    System.out.println("onDialogClosed");
                    closed_.countDown();
                }
            });
            addResource(FIRST_URL, page("first"), "text/html");
            addResource(SECOND_URL, page("second"), "text/html");
            createBrowser(FIRST_URL, true /* useOSR */);
        }

        private static String page(String message) {
            return "<html><body onload=\"setTimeout(() => alert('" + message
                    + "'), 0)\"></body></html>";
        }
    }

    @Test
    void oldCallbackIsCollected() throws Exception {
        openTwoDialogs(false);
    }

    // Control: keep the old callback.
    @Test
    void oldCallbackIsKept() throws Exception {
        openTwoDialogs(true);
    }

    private static void openTwoDialogs(boolean keepFirst) throws Exception {
        AtomicReference<DialogFrame> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(new DialogFrame()));
        DialogFrame frame = ref.get();
        CefJSDialogCallback second = null;
        CefJSDialogCallback first = null;
        try {
            first = frame.dialogs_.poll(10, TimeUnit.SECONDS);
            assertNotNull(first, "The first dialog did not open");
            // Leave the page while its dialog is open.
            frame.browser_.loadURL(SECOND_URL);
            second = frame.dialogs_.poll(10, TimeUnit.SECONDS);
            assertNotNull(second, "The second dialog did not open");

            WeakReference<CefJSDialogCallback> collected = new WeakReference<>(first);
            if (!keepFirst) {
                first = null;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (collected.get() != null && System.nanoTime() < deadline) {
                    System.gc();
                    Thread.sleep(20);
                }
                assertNull(collected.get(), "The first callback was not collected");
                System.runFinalization();
            }
            // Nobody has answered the second dialog yet.
            assertFalse(frame.closed_.await(3, TimeUnit.SECONDS),
                    "onDialogClosed() was called while the second dialog is open");
        } finally {
            if (first != null) first.Continue(false, "");
            if (second != null) second.Continue(true, "");
            SwingUtilities.invokeAndWait(frame::terminateTest);
            frame.awaitCompletion();
        }
    }
}

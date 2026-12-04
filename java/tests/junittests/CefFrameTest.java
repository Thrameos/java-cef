// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Vector;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test CefFrame and the CefBrowser frame accessors with a page that contains
// a named iframe.
@ExtendWith(TestSetupExtension.class)
class CefFrameTest {
    private static final String MAIN_URL = "https://frame.test/main.html";
    private static final String CHILD_URL = "https://frame.test/child.html";
    private static final long TIMEOUT_SECONDS = 10;

    private static final class FrameTestFrame extends TestFrame {
        // Main frame loads, in order.
        final BlockingQueue<String> loads = new LinkedBlockingQueue<>();
        final BlockingQueue<String> titles = new LinkedBlockingQueue<>();
        // Textarea values reported by input events.
        final BlockingQueue<String> inputs = new LinkedBlockingQueue<>();
        // Copy events.
        final BlockingQueue<String> copies = new LinkedBlockingQueue<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        FrameTestFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (title.startsWith("result:")) {
                        titles.add(title);
                    } else if (title.startsWith("input:")) {
                        inputs.add(title.substring(title.indexOf(':', 6) + 1));
                    } else if (title.startsWith("copy:")) {
                        copies.add(title);
                    }
                }
            });
            addResource(MAIN_URL,
                    "<html><head><title>Main</title></head><body><p>Main text</p>"
                            + "<textarea id='t'>abc</textarea>"
                            + "<script>var n=0;t.oninput=function(){"
                            + "document.title='input:'+(++n)+':'+t.value;};"
                            + "t.oncopy=function(){document.title='copy:'+(++n);};</script>"
                            + "<iframe name='child' src='" + CHILD_URL + "'></iframe>"
                            + "</body></html>",
                    "text/html");
            addResource(CHILD_URL, "<html><body>Child text</body></html>", "text/html");
            createBrowser(MAIN_URL, true /* useOSR */);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loads.add(frame.getURL());
        }

        String awaitLoad() throws Exception {
            String url = loads.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(url, "load timed out");
            return url;
        }

        private int scripts_ = 0;

        // Runs the script, which must set the title to PREFIX + value, and
        // returns the value. A unique prefix makes every title change.
        String evaluate(CefFrame frame, String script) throws Exception {
            String prefix = "result:" + (++scripts_) + ":";
            frame.executeJavaScript(
                    script.replace("PREFIX", "'" + prefix + "'"), frame.getURL(), 0);
            String title = titles.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(title, "script timed out: " + script);
            assertTrue(title.startsWith(prefix), title);
            return title.substring(prefix.length());
        }

        // Waits for the next copy event.
        void awaitCopy() throws Exception {
            assertNotNull(copies.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS), "copy timed out");
        }

        // Returns the textarea value after the next input event.
        String awaitInput() throws Exception {
            String value = inputs.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(value, "input timed out");
            return value;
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

    private static FrameTestFrame open() throws Exception {
        AtomicReference<FrameTestFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new FrameTestFrame()));
        assertEquals(MAIN_URL, frame.get().awaitLoad());
        return frame.get();
    }

    private static String visit(java.util.function.Consumer<org.cef.callback.CefStringVisitor> call)
            throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        call.accept(result::complete);
        return result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void mainAndChildFrames() throws Exception {
        FrameTestFrame test = open();
        try {
            CefBrowser browser = test.browser_;
            assertEquals(2, browser.getFrameCount());

            CefFrame main = browser.getMainFrame();
            assertTrue(main.isMain());
            assertTrue(main.isValid());
            assertEquals(MAIN_URL, main.getURL());
            assertNull(main.getParent());
            String mainId = main.getIdentifier();
            assertFalse(mainId.isEmpty());

            CefFrame child = browser.getFrameByName("child");
            assertNotNull(child);
            assertFalse(child.isMain());
            assertTrue(child.isValid());
            assertEquals("child", child.getName());
            assertEquals(CHILD_URL, child.getURL());
            String childId = child.getIdentifier();
            assertNotEquals(mainId, childId);
            CefFrame parent = child.getParent();
            assertNotNull(parent);
            assertEquals(mainId, parent.getIdentifier());

            Vector<String> ids = browser.getFrameIdentifiers();
            assertEquals(2, ids.size());
            assertTrue(ids.contains(mainId));
            assertTrue(ids.contains(childId));
            assertTrue(browser.getFrameNames().contains("child"));
            assertEquals(CHILD_URL, browser.getFrameByIdentifier(childId).getURL());
            assertNull(browser.getFrameByName("missing"));
        } finally {
            test.closeAndWait();
        }
    }

    @Test
    void executeJavaScriptRunsInTargetFrame() throws Exception {
        FrameTestFrame test = open();
        try {
            CefFrame child = test.browser_.getFrameByName("child");
            // The child is same-origin, so it can set the main frame title.
            assertEquals("/child.html",
                    test.evaluate(child, "parent.document.title=PREFIX+location.pathname;"));
            assertEquals("/main.html",
                    test.evaluate(test.browser_.getMainFrame(),
                            "document.title=PREFIX+location.pathname;"));
        } finally {
            test.closeAndWait();
        }
    }

    @Test
    void sourceAndText() throws Exception {
        FrameTestFrame test = open();
        try {
            String source = visit(test.browser_::getSource);
            assertTrue(source.contains("<textarea id=\"t\">abc</textarea>"), source);
            String text = visit(test.browser_::getText);
            assertTrue(text.contains("Main text"), text);
            assertFalse(text.contains("<p>"), text);
        } finally {
            test.closeAndWait();
        }
    }

    // Uses the system clipboard.
    @Test
    void editingCommands() throws Exception {
        FrameTestFrame test = open();
        try {
            CefFrame main = test.browser_.getMainFrame();
            test.browser_.setFocus(true);
            String report = "document.title=PREFIX+t.value;";
            assertEquals("abc", test.evaluate(main, "t.focus();" + report));

            main.selectAll();
            main.copy();
            // Editing commands are not ordered with executeJavaScript(), so
            // wait for the copy before moving the caret.
            test.awaitCopy();
            assertEquals("abc", test.evaluate(main, "t.setSelectionRange(3,3);" + report));
            main.paste();
            assertEquals("abcabc", test.awaitInput());
            main.undo();
            assertEquals("abc", test.awaitInput());
            main.redo();
            assertEquals("abcabc", test.awaitInput());
            main.selectAll();
            main.cut();
            assertEquals("", test.awaitInput());
            main.paste();
            assertEquals("abcabc", test.awaitInput());
        } finally {
            test.closeAndWait();
        }
    }
}

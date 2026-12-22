// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.Dimension;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

// Tests resizing the component of an off-screen browser.
@ExtendWith(TestSetupExtension.class)
class OsrResizeTest {
    private static final String TEST_URL = "https://osr-resize.test/test.html";
    // The page repaints all the time, so that the component is redrawn, and its new
    // size reaches CEF, at any height.
    private static final String TEST_CONTENT = "<html><head><title>READY</title></head><body>"
            + "<script>onresize=()=>document.title='HEIGHT:'+innerHeight;"
            + "let n=0;setInterval(()=>document.body.style.background=++n%2?'red':'blue',20);"
            + "</script></body></html>";

    // An off-screen browser in the top half of a split pane.
    private static class SplitFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        JSplitPane split_;

        @Override
        protected void setupTest() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL, TEST_CONTENT, "text/html");

            browser_ = client_.createBrowser(TEST_URL, true /* useOSR */, false);
            Component component = browser_.getUIComponent();
            component.setMinimumSize(new Dimension(0, 0));
            split_ = new JSplitPane(JSplitPane.VERTICAL_SPLIT, component, new JPanel());
            split_.setBorder(null);
            split_.setDividerLocation(300);
            getContentPane().add(split_);
            setSize(800, 600);
            setVisible(true);
            super.setupTest();
        }

        void awaitTitle(String expected) throws InterruptedException {
            String last = null;
            for (;;) {
                String title = titles_.poll(20, TimeUnit.SECONDS);
                if (title == null) break;
                last = title;
                if (title.equals(expected)) return;
            }
            assertEquals(expected, last, "page title");
        }

        void setBrowserHeight(int height) throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                split_.setDividerLocation(height);
                split_.validate();
            });
        }
    }

    // Shrinks the browser to |height|, then checks that it still follows a resize.
    private void shrinkAndRestore(int height) throws Exception {
        AtomicReference<SplitFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new SplitFrame()));
        try {
            frame.get().awaitTitle("READY");
            frame.get().setBrowserHeight(200);
            frame.get().awaitTitle("HEIGHT:200");

            frame.get().setBrowserHeight(height);
            int[] actual = {-1};
            SwingUtilities.invokeAndWait(
                    () -> actual[0] = frame.get().browser_.getUIComponent().getHeight());
            assertEquals(height, actual[0]);
            // Stay at this height for some repaints.
            frame.get().browser_.executeJavaScript(
                    "setTimeout(()=>document.title='SHRUNK',1000)", "", 0);
            frame.get().awaitTitle("SHRUNK");

            frame.get().setBrowserHeight(250);
            frame.get().awaitTitle("HEIGHT:250");
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }

    @Test
    void shrinkToSmallHeight() throws Exception {
        shrinkAndRestore(10);
    }

    // A split pane can give the component no height at all.
    @Test
    void shrinkToZeroHeight() throws Exception {
        shrinkAndRestore(0);
    }
}

// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Robot;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DragSource;
import java.awt.event.InputEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

// A page that asks for a copy must get a normal drag, without keys, from a source that
// allows copy and move.
@ExtendWith(TestSetupExtension.class)
class OsrDropEffectTest {
    private static final String TEST_URL = "https://osr-drop-effect.test/";

    private static class DragFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        final JPanel source_ = createSource(new StringSelection("data"));

        DragFrame(String dropEffect) {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body style='height:500px'><script>"
                            + "onmousemove=()=>document.title='MOVED';"
                            + "ondragover=e=>{e.preventDefault();"
                            + "e.dataTransfer.dropEffect='" + dropEffect + "';"
                            + "document.title='OVER'};"
                            + "ondragleave=()=>document.title='REFUSED';"
                            + "ondrop=e=>{e.preventDefault();document.title='DROPPED'};"
                            + "</script></body></html>",
                    "text/html");
            getContentPane().add(source_, BorderLayout.SOUTH);
            createBrowser(TEST_URL, true /* useOSR */);
            setLocation(150, 120);
            toFront();
        }

        // Returns the rest of the first title that starts with |prefix|.
        String awaitTitle(String prefix, String message) throws InterruptedException {
            List<String> seen = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            for (;;) {
                String title = titles_.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (title == null) break;
                if (title.startsWith(prefix)) return title.substring(prefix.length());
                seen.add(title);
            }
            return fail(message + ", titles: " + seen);
        }
    }

    private static Point onScreen(Component component, int x, int y) throws Exception {
        Point point = new Point(x, y);
        SwingUtilities.invokeAndWait(() -> SwingUtilities.convertPointToScreen(point, component));
        return point;
    }

    // Input is ignored until the page has been drawn.
    private static void awaitPage(DragFrame frame, Robot robot) throws Exception {
        frame.awaitTitle("READY", "The page did not load");
        Point point = onScreen(frame.browser_.getUIComponent(), 100, 100);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        for (int i = 0; !frame.titles_.contains("MOVED"); i++) {
            assertTrue(System.nanoTime() < deadline, "The page did not see the mouse");
            robot.mouseMove(point.x + i % 2, point.y);
        }
    }

    // A component from which the user can drag |data|.
    private static JPanel createSource(Transferable data) {
        JPanel source = new JPanel();
        source.setPreferredSize(new Dimension(100, 100));
        new DragSource().createDefaultDragGestureRecognizer(
                source, DnDConstants.ACTION_COPY_OR_MOVE, event -> event.startDrag(null, data));
        return source;
    }

    // Drags to a page that sets |dropEffect|. Returns "DROPPED" or "REFUSED".
    private static String drag(String dropEffect) throws Exception {
        Robot robot = new Robot();
        robot.setAutoDelay(20);
        AtomicReference<DragFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DragFrame(dropEffect)));
        try {
            awaitPage(frame.get(), robot);
            Point start = onScreen(frame.get().source_, 200, 50);
            Point end = onScreen(frame.get().browser_.getUIComponent(), 100, 100);
            robot.mouseMove(start.x, start.y);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            try {
                for (int i = 1; i <= 10; i++) robot.mouseMove(start.x + 3 * i, start.y);
                robot.waitForIdle();
                for (int i = 10; i >= 0; i--) robot.mouseMove(end.x + i, end.y);
                frame.get().awaitTitle("OVER", "The page did not see the drag");
                for (int i = 0; i < 10; i++) robot.mouseMove(end.x + i, end.y);
                robot.waitForIdle();
            } finally {
                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            for (;;) {
                String title = frame.get().titles_.poll(
                        deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (title == null) return fail("The page did not see the end of the drag");
                if (title.equals("DROPPED") || title.equals("REFUSED")) return title;
            }
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
            // JCEF leaves its drag data to the garbage collector, and Debug builds of CEF
            // do not shut down while it exists.
            System.gc();
            System.runFinalization();
        }
    }

    @Test
    void copy() throws Exception {
        assertEquals("DROPPED", drag("copy"));
    }

    // Controls
    @Test
    void move() throws Exception {
        assertEquals("DROPPED", drag("move"));
    }

    @Test
    void none() throws Exception {
        assertEquals("REFUSED", drag("none"));
    }
}

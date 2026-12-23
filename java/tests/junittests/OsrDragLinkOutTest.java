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
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.InputEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

// A link or image dragged out of an off-screen page must reach the drop target.
@ExtendWith(TestSetupExtension.class)
class OsrDragLinkOutTest {
    private static final String TEST_URL = "https://osr-drag-link-out.test/";

    private static class DragFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        final BlockingQueue<String> dropped_ = new LinkedBlockingQueue<>();
        final JPanel target_ = new JPanel();

        DragFrame(String element) {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body style='margin:0'>" + element
                            + "<script>onmousemove=()=>document.title='MOVED';"
                            + "addEventListener('dragstart',()=>document.title='START');"
                            + "</script></body></html>",
                    "text/html");
            target_.setPreferredSize(new Dimension(100, 100));
            new DropTarget(target_, new DropTargetAdapter() {
                @Override
                public void drop(DropTargetDropEvent event) {
                    event.acceptDrop(event.getDropAction());
                    List<DataFlavor> flavors = event.getCurrentDataFlavorsAsList();
                    System.out.println("flavors: " + flavors);
                    try {
                        dropped_.add((String) event.getTransferable().getTransferData(
                                DataFlavor.stringFlavor));
                    } catch (IOException | UnsupportedFlavorException e) {
                        dropped_.add(e.toString());
                    }
                    event.dropComplete(true);
                }
            });
            getContentPane().add(target_, BorderLayout.SOUTH);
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

    // Drags |element| from the page to a Swing component. Returns the text it receives.
    private static String drag(String element) throws Exception {
        Robot robot = new Robot();
        robot.setAutoDelay(20);
        AtomicReference<DragFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DragFrame(element)));
        try {
            awaitPage(frame.get(), robot);
            Point start = onScreen(frame.get().browser_.getUIComponent(), 100, 100);
            Point end = onScreen(frame.get().target_, 200, 50);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            try {
                for (int i = 1; i <= 10; i++) robot.mouseMove(start.x + 3 * i, start.y);
                frame.get().awaitTitle("START", "The drag did not start");
                robot.waitForIdle();
                for (int i = 10; i >= 0; i--) robot.mouseMove(end.x + i, end.y);
                robot.waitForIdle();
            } finally {
                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            }
            String text = frame.get().dropped_.poll(10, TimeUnit.SECONDS);
            return text != null ? text : fail("Nothing was dropped");
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }

    @Test
    void link() throws Exception {
        assertEquals("https://link.test/",
                drag("<a href='https://link.test/' style='display:block;height:300px'>link</a>"));
    }

    // The image data is a 1x1 GIF.
    @Test
    void image() throws Exception {
        String text = drag("<img style='width:300px;height:300px' src='data:image/gif;base64,"
                + "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7'>");
        assertTrue(!text.isEmpty(), "The drop target got empty text and nothing else");
    }

    // Control
    @Test
    void text() throws Exception {
        assertEquals("text",
                drag("<div draggable=true style='height:300px' "
                        + "ondragstart=\"event.dataTransfer.setData('text','text')\"></div>"));
    }
}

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
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.InputEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

// Drags something out of an off-screen page with the real mouse and checks what the
// page is told about the end of the drag.
@ExtendWith(TestSetupExtension.class)
class OsrDragSourceResultTest {
    private static final String TEST_URL = "https://osr-drag-source.test/";

    private static class DragFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();

        // Accepts drops with the action that the user selected.
        final JPanel target_ = new JPanel();
        // Does not accept drops.
        final JPanel noTarget_ = new JPanel();

        DragFrame(String effect) {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body style='margin:0'>"
                            + "<div draggable=true style='width:300px;height:300px;background:red'>"
                            + "</div><script>onmousemove=()=>document.title='MOVED';"
                            + "ondragstart=e=>{e.dataTransfer.effectAllowed='" + effect + "';"
                            + "e.dataTransfer.setData('text','data');document.title='START'};"
                            + "ondragend=e=>document.title="
                            + "'END:'+e.dataTransfer.dropEffect+' '+e.clientX+' '+e.clientY;"
                            + "</script></body></html>",
                    "text/html");
            target_.setPreferredSize(new Dimension(100, 100));
            noTarget_.setPreferredSize(new Dimension(100, 100));
            new DropTarget(target_, new DropTargetAdapter() {
                @Override
                public void drop(DropTargetDropEvent event) {
                    event.acceptDrop(event.getDropAction());
                    event.dropComplete(true);
                }
            });
            getContentPane().add(target_, BorderLayout.SOUTH);
            getContentPane().add(noTarget_, BorderLayout.NORTH);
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

    // Drags with |effect| to a component that accepts the drop or not. Returns the drop
    // effect and the position that the page gets, relative to the drop position.
    private static String drag(String effect, boolean accept) throws Exception {
        Robot robot = new Robot();
        robot.setAutoDelay(20);
        AtomicReference<DragFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DragFrame(effect)));
        try {
            frame.get().awaitTitle("READY", "The page did not load");
            Component browser = frame.get().browser_.getUIComponent();
            Point start = onScreen(browser, 100, 100);
            // Input is ignored until the page has been drawn.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            for (int i = 0; !frame.get().titles_.contains("MOVED"); i++) {
                assertTrue(System.nanoTime() < deadline, "The page did not see the mouse");
                robot.mouseMove(start.x + i % 2, start.y);
            }
            Component target = accept ? frame.get().target_ : frame.get().noTarget_;
            Point end = onScreen(target, 200, 50);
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
            String[] result = frame.get()
                                      .awaitTitle("END:", "The page was not told about the end")
                                      .split(" ");
            Point origin = onScreen(browser, 0, 0);
            Point position = new Point(Integer.parseInt(result[1]), Integer.parseInt(result[2]));
            position.translate(origin.x - end.x, origin.y - end.y);
            return result[0] + " off by " + position.x + "," + position.y;
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }

    // Control
    @Test
    void acceptedCopyIsReported() throws Exception {
        assertEquals("copy", drag("copy", true).split(" ")[0]);
    }

    @Test
    void acceptedMoveIsReported() throws Exception {
        assertEquals("move", drag("move", true).split(" ")[0]);
    }

    @Test
    void refusedCopyIsReported() throws Exception {
        assertEquals("none", drag("copy", false).split(" ")[0]);
    }

    @Test
    void positionIsRelativeToPage() throws Exception {
        assertEquals("copy off by 0,0", drag("copy", true));
    }
}

// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.Point;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionListener;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;
import javax.swing.Timer;

// A page in an off-screen browser must see which modifier keys are held while
// something is dragged over it.
@ExtendWith(TestSetupExtension.class)
class OsrDragModifiersTest {
    private static final String TEST_URL = "https://osr-drag-modifiers.test/";
    private static final Point LOCATION = new Point(100, 100);

    private static class DragFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();

        DragFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body style='height:500px'><script>"
                            + "const keys=e=>'ctrl='+e.ctrlKey+' shift='+e.shiftKey;"
                            + "ondragover=e=>document.title='DRAG:'+keys(e);"
                            + "onmousemove=e=>document.title='MOVE:'+keys(e);"
                            + "</script></body></html>",
                    "text/html");
            createBrowser(TEST_URL, true /* useOSR */);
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

    // AWT selects the action from the keys that the user holds: Ctrl is a copy, and
    // Ctrl with Shift is a link.
    private static class DragEvent extends DropTargetDragEvent {
        DragEvent(DropTarget target, int action) {
            super(target.getDropTargetContext(), LOCATION, action,
                    DnDConstants.ACTION_COPY_OR_MOVE | DnDConstants.ACTION_LINK);
        }

        @Override
        public Transferable getTransferable() {
            return new StringSelection("dragged text");
        }
    }

    private String drag(int action) throws Exception {
        AtomicReference<DragFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DragFrame()));
        try {
            frame.get().awaitTitle("READY", "The page did not load");
            DropTarget target = frame.get().browser_.getUIComponent().getDropTarget();
            SwingUtilities.invokeAndWait(() -> {
                target.dragEnter(new DragEvent(target, action));
                target.dragOver(new DragEvent(target, action));
            });
            return frame.get().awaitTitle("DRAG:", "The page did not see the drag");
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }

    @Test
    void ctrlIsSeenInDrag() throws Exception {
        assertEquals("ctrl=true shift=false", drag(DnDConstants.ACTION_COPY));
    }

    @Test
    void ctrlAndShiftAreSeenInDrag() throws Exception {
        assertEquals("ctrl=true shift=true", drag(DnDConstants.ACTION_LINK));
    }

    // Control: a normal mouse move reports the keys.
    @Test
    void ctrlAndShiftAreSeenInMouseMove() throws Exception {
        AtomicReference<DragFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DragFrame()));
        try {
            frame.get().awaitTitle("READY", "The page did not load");
            Component component = frame.get().browser_.getUIComponent();
            // Input is ignored until the page has been drawn.
            Timer timer = new Timer(100, event -> {
                MouseEvent moved = new MouseEvent(component, MouseEvent.MOUSE_MOVED,
                        System.currentTimeMillis(),
                        InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK, LOCATION.x,
                        LOCATION.y, 0, false);
                for (MouseMotionListener listener : component.getMouseMotionListeners())
                    listener.mouseMoved(moved);
            });
            timer.start();
            assertEquals("ctrl=true shift=true",
                    frame.get().awaitTitle("MOVE:", "The page did not see the mouse"));
            timer.stop();
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }
}

// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Point;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Tests what an off-screen browser reports to the source of a drag that is
// dropped on it.
@ExtendWith(TestSetupExtension.class)
class OsrDropResultTest {
    private static final String TEST_URL = "https://osr-drop.test/test.html";
    private static final Point LOCATION = new Point(100, 100);

    private static class DropFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();
        private final String script_;

        DropFrame(String script) {
            script_ = script;
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body style='height:500px'><script>"
                            + script_ + "</script></body></html>",
                    "text/html");
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            createBrowser(TEST_URL, true /* useOSR */);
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
    }

    private static class DragEvent extends DropTargetDragEvent {
        DragEvent(DropTarget target) {
            super(target.getDropTargetContext(), LOCATION, DnDConstants.ACTION_MOVE,
                    DnDConstants.ACTION_COPY_OR_MOVE);
        }

        @Override
        public Transferable getTransferable() {
            return new StringSelection("dragged text");
        }
    }

    // Records what the drag source would be told.
    private static class DropEvent extends DropTargetDropEvent {
        int acceptedAction_ = DnDConstants.ACTION_NONE;
        boolean success_ = false;

        DropEvent(DropTarget target) {
            super(target.getDropTargetContext(), LOCATION, DnDConstants.ACTION_MOVE,
                    DnDConstants.ACTION_COPY_OR_MOVE);
        }

        @Override
        public void acceptDrop(int dropAction) {
            acceptedAction_ = dropAction;
        }

        @Override
        public void rejectDrop() {}

        @Override
        public void dropComplete(boolean success) {
            success_ = success;
        }

        // Swing text components delete the dragged text in this case.
        boolean isCompletedMove() {
            return success_ && acceptedAction_ == DnDConstants.ACTION_MOVE;
        }
    }

    private DropEvent dragAndDrop(String script, String titleAfterDrop) throws Exception {
        AtomicReference<DropFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DropFrame(script)));
        try {
            DropTarget target = frame.get().browser_.getUIComponent().getDropTarget();
            frame.get().awaitTitle("READY");
            SwingUtilities.invokeAndWait(() -> {
                target.dragEnter(new DragEvent(target));
                target.dragOver(new DragEvent(target));
            });
            // The page has seen the drag and decided whether to accept it.
            frame.get().awaitTitle("OVER");

            DropEvent drop = new DropEvent(target);
            SwingUtilities.invokeAndWait(() -> target.drop(drop));
            if (titleAfterDrop != null) frame.get().awaitTitle(titleAfterDrop);
            return drop;
        } finally {
            SwingUtilities.invokeLater(() -> frame.get().terminateTest());
            frame.get().awaitCompletion();
        }
    }

    @Test
    void acceptedMoveIsReported() throws Exception {
        DropEvent drop = dragAndDrop("ondragover=e=>{e.preventDefault();"
                        + "e.dataTransfer.dropEffect='move';document.title='OVER'};"
                        + "ondrop=e=>{e.preventDefault();"
                        + "document.title=e.dataTransfer.getData('text')}",
                "dragged text");
        assertEquals(DnDConstants.ACTION_MOVE, drop.acceptedAction_);
        assertEquals(true, drop.success_);
    }

    // A page that does not cancel dragover does not accept the drop, so the
    // source must keep its data.
    @Test
    void refusedMoveIsNotReported() throws Exception {
        DropEvent drop = dragAndDrop("ondragover=()=>document.title='OVER'", null);
        assertFalse(drop.isCompletedMove(), "refused drop was reported as a completed move");
    }
}

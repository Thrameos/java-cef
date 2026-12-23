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

import java.awt.Point;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JEditorPane;
import javax.swing.SwingUtilities;

// Formatted text dropped on an off-screen page must arrive as plain text and as HTML.
@ExtendWith(TestSetupExtension.class)
class OsrDropTextFormatTest {
    private static final String TEST_URL = "https://osr-drop-text-format.test/";
    private static final Point LOCATION = new Point(100, 100);

    private static class DropFrame extends TestFrame {
        final BlockingQueue<String> titles_ = new LinkedBlockingQueue<>();

        DropFrame() {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    titles_.add(title);
                }
            });
            addResource(TEST_URL,
                    "<html><head><title>READY</title></head><body style='height:500px'><script>"
                            + "let n=0;ondragover=e=>{e.preventDefault();document.title='OVER'+(++n)};"
                            + "ondrop=e=>{e.preventDefault();const d=e.dataTransfer;"
                            + "document.title='DROP:'+(location.search=='?html'?"
                            + "/<b>bold<.b>/.test(d.getData('text/html')):d.getData('text/plain'))"
                            + "};</script></body></html>",
                    "text/html");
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

    // Offers plain text first and then HTML.
    private static class PlainThenHtml implements Transferable {
        @Override
        public DataFlavor[] getTransferDataFlavors() {
            return new DataFlavor[] {DataFlavor.stringFlavor, DataFlavor.fragmentHtmlFlavor};
        }

        @Override
        public boolean isDataFlavorSupported(DataFlavor flavor) {
            return flavor.equals(DataFlavor.stringFlavor)
                    || flavor.equals(DataFlavor.fragmentHtmlFlavor);
        }

        @Override
        public Object getTransferData(DataFlavor flavor) {
            return flavor.equals(DataFlavor.stringFlavor) ? "some bold text"
                                                          : "some <b>bold</b> text";
        }
    }

    // Returns what Swing offers when the user drags "some bold text" out of an HTML text
    // component.
    private static Transferable swingHtml() {
        JEditorPane pane = new JEditorPane("text/html", "some <b>bold</b> text");
        pane.selectAll();
        Clipboard clipboard = new Clipboard("test");
        pane.getTransferHandler().exportToClipboard(pane, clipboard, DnDConstants.ACTION_COPY);
        return clipboard.getContents(null);
    }

    // Drops |data| on the page, which reads one format.
    private static String drop(Transferable data, String format) throws Exception {
        AtomicReference<DropFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            frame.set(new DropFrame());
            frame.get().createBrowser(TEST_URL + "?" + format, true /* useOSR */);
        });
        try {
            frame.get().awaitTitle("READY", "The page did not load");
            DropTarget target = frame.get().browser_.getUIComponent().getDropTarget();
            DropTargetDragEvent drag = new DropTargetDragEvent(target.getDropTargetContext(),
                    LOCATION, DnDConstants.ACTION_COPY, DnDConstants.ACTION_COPY) {
                @Override
                public Transferable getTransferable() {
                    return data;
                }
            };
            SwingUtilities.invokeAndWait(() -> target.dragEnter(drag));
            // A drop is refused until the browser knows that the page accepts it, which it
            // does when the page sees the next event.
            for (int i = 1; i <= 3; i++) {
                SwingUtilities.invokeAndWait(() -> target.dragOver(drag));
                frame.get().awaitTitle("OVER" + i, "The page did not see the drag");
            }
            SwingUtilities.invokeAndWait(
                    ()
                            -> target.drop(new DropTargetDropEvent(target.getDropTargetContext(),
                                    LOCATION, DnDConstants.ACTION_COPY, DnDConstants.ACTION_COPY) {
                        @Override
                        public void acceptDrop(int action) {}

                        @Override
                        public void dropComplete(boolean success) {}
                    }));
            return frame.get().awaitTitle("DROP:", "The page did not get the drop").trim();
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
    void plainTextBeforeHtml() throws Exception {
        assertEquals("some bold text", drop(new PlainThenHtml(), "plain"));
    }

    @Test
    void htmlFromSwing() throws Exception {
        assertEquals("true", drop(swingHtml(), "html"));
    }

    // Controls
    @Test
    void plainTextFromSwing() throws Exception {
        assertEquals("some bold text", drop(swingHtml(), "plain"));
    }

    @Test
    void onlyPlainText() throws Exception {
        assertEquals("some bold text", drop(new StringSelection("some bold text"), "plain"));
    }
}

// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefContextMenuParams;
import org.cef.callback.CefContextMenuParams.MediaType;
import org.cef.callback.CefContextMenuParams.TypeFlags;
import org.cef.callback.CefMenuModel;
import org.cef.handler.CefContextMenuHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;

import javax.swing.SwingUtilities;
import javax.swing.Timer;

// A canvas must be reported as a media element with its own type.
@ExtendWith(TestSetupExtension.class)
class MenuCanvasTypeTest {
    // Right-clicks the page until a menu is requested, then closes the browser.
    private static class MenuFrame extends TestFrame {
        private static final String URL = "https://menu-canvas.test/";
        private final Timer clickTimer_ = new Timer(100, event -> rightClick());
        boolean gotMenu_ = false;
        MediaType type_;
        int typeFlags_;

        @Override
        protected void setupTest() {
            addResource(URL,
                    "<html><body style='margin:0'>"
                            + "<canvas width='300' height='200' style='background:red'></canvas></body></html>",
                    "text/html");
            client_.addContextMenuHandler(new CefContextMenuHandlerAdapter() {
                @Override
                public void onBeforeContextMenu(CefBrowser browser, CefFrame frame,
                        CefContextMenuParams params, CefMenuModel model) {
                    if (!gotMenu_) {
                        gotMenu_ = true;
                        type_ = params.getMediaType();
                        typeFlags_ = params.getTypeFlags();
                        clickTimer_.stop();
                        SwingUtilities.invokeLater(() -> terminateTest());
                    }
                    // An empty model suppresses the native menu.
                    model.clear();
                }
            });
            createBrowser(URL, true /* useOSR */);
            super.setupTest();
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            SwingUtilities.invokeLater(() -> clickTimer_.start());
        }

        private void rightClick() {
            browser_.setFocus(true);
            Component component = browser_.getUIComponent();
            long when = System.currentTimeMillis();
            MouseEvent pressed = new MouseEvent(component, MouseEvent.MOUSE_PRESSED, when,
                    InputEvent.BUTTON3_DOWN_MASK, 50, 40, 1, true, MouseEvent.BUTTON3);
            MouseEvent released = new MouseEvent(component, MouseEvent.MOUSE_RELEASED, when, 0, 50,
                    40, 1, true, MouseEvent.BUTTON3);
            for (MouseListener listener : component.getMouseListeners()) {
                listener.mousePressed(pressed);
                listener.mouseReleased(released);
            }
        }
    }

    @Test
    void canvasHasMediaType() {
        MenuFrame frame = new MenuFrame();
        frame.awaitCompletion();

        assertTrue(frame.gotMenu_);
        // CEF says that a media element was clicked, so there must be a type for it.
        assertNotEquals(0, frame.typeFlags_ & TypeFlags.CM_TYPEFLAG_MEDIA);
        assertNotEquals(MediaType.CM_MEDIATYPE_NONE, frame.type_);
    }
}

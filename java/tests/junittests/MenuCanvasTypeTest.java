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

// Right-clicking a <canvas> must report its media type. In CEF the canvas is
// a media node: GetTypeFlags() sets CM_TYPEFLAG_MEDIA and GetMediaType()
// returns CM_MEDIATYPE_CANVAS. The native binding's media-type switch has no
// case for CM_MEDIATYPE_CANVAS, so it falls through to CM_MEDIATYPE_NONE even
// though the same params report the node as media. A canvas is therefore
// reported with no media type at all.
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
                            + "<canvas id='c' width='300' height='200'"
                            + " style='display:block;width:300px;height:200px'></canvas>"
                            + "<script>var x=document.getElementById('c').getContext('2d');"
                            + "x.fillStyle='#4080ff';x.fillRect(0,0,300,200);</script>"
                            + "</body></html>",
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
    void canvasReportsMediaType() {
        MenuFrame frame = new MenuFrame();
        frame.awaitCompletion();

        assertTrue(frame.gotMenu_, "no context menu was requested");
        // CEF classifies the canvas as a media node, so the context menu it
        // reports is a media context menu.
        assertTrue((frame.typeFlags_ & TypeFlags.CM_TYPEFLAG_MEDIA) != 0,
                "canvas was not reported as a media node; typeFlags 0x"
                        + Integer.toHexString(frame.typeFlags_));
        // ... but its media type must then not be NONE.
        assertNotEquals(MediaType.CM_MEDIATYPE_NONE, frame.type_,
                "canvas media node reported media type NONE; typeFlags 0x"
                        + Integer.toHexString(frame.typeFlags_));
    }
}

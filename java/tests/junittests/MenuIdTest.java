// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefContextMenuParams;
import org.cef.callback.CefMenuModel;
import org.cef.callback.CefMenuModel.MenuId;
import org.cef.handler.CefContextMenuHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.Locale;

import javax.swing.SwingUtilities;
import javax.swing.Timer;

// The MenuId constants must match the commands in the default menu.
@ExtendWith(TestSetupExtension.class)
class MenuIdTest {
    // Right-clicks the page until a menu is requested, then closes the browser.
    private static class MenuFrame extends TestFrame {
        private static final String URL = "https://menu-id.test/";
        private final Timer clickTimer_ = new Timer(100, event -> rightClick());
        boolean gotMenu_ = false;
        String copy_;
        String delete_;
        String selectAll_;

        @Override
        protected void setupTest() {
            addResource(URL,
                    "<html><body style='margin:0'>"
                            + "<textarea style='width:300px;height:200px'>text</textarea></body></html>",
                    "text/html");
            client_.addContextMenuHandler(new CefContextMenuHandlerAdapter() {
                @Override
                public void onBeforeContextMenu(CefBrowser browser, CefFrame frame,
                        CefContextMenuParams params, CefMenuModel model) {
                    if (!gotMenu_) {
                        gotMenu_ = true;
                        copy_ = label(model, MenuId.MENU_ID_COPY);
                        delete_ = label(model, MenuId.MENU_ID_DELETE);
                        selectAll_ = label(model, MenuId.MENU_ID_SELECT_ALL);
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

        private static String label(CefMenuModel model, int commandId) {
            return model.getLabel(commandId).replace("&", "").toLowerCase(Locale.ROOT);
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
    void editCommandsMatchDefaultMenu() {
        MenuFrame frame = new MenuFrame();
        frame.awaitCompletion();

        assertTrue(frame.gotMenu_);
        assertEquals("copy", frame.copy_);
        assertEquals("delete", frame.delete_);
        assertEquals("select all", frame.selectAll_);
    }
}

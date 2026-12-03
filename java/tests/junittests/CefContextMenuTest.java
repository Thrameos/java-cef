// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefContextMenuParams;
import org.cef.callback.CefContextMenuParams.MediaType;
import org.cef.callback.CefContextMenuParams.TypeFlags;
import org.cef.callback.CefMenuModel;
import org.cef.callback.CefMenuModel.MenuItemType;
import org.cef.handler.CefContextMenuHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.misc.IntRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;
import javax.swing.Timer;

// Test CefContextMenuParams and CefMenuModel from a right-click in an OSR browser.
@ExtendWith(TestSetupExtension.class)
class CefContextMenuTest {
    private static final String URL = "https://contextmenu.test/page.html";
    private static final int X = 50;
    private static final int Y = 40;

    private static final class ContextMenuFrame extends TestFrame {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> menuChecked = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        private Timer clickTimer_;

        ContextMenuFrame() {
            setAutoRequestFocus(false);
            setFocusableWindowState(false);
            client_.addContextMenuHandler(new CefContextMenuHandlerAdapter() {
                @Override
                public void onBeforeContextMenu(CefBrowser browser, CefFrame frame,
                        CefContextMenuParams params, CefMenuModel model) {
                    try {
                        if (menuChecked.isDone()) return;
                        checkParams(params);
                        checkModel(model);
                        checkModelByIndex(model);
                        menuChecked.complete(null);
                    } catch (Throwable failure) {
                        menuChecked.completeExceptionally(failure);
                    } finally {
                        // An empty model suppresses the native menu.
                        model.clear();
                    }
                }
            });
            // An empty page so the click target is always the page itself.
            addResource(URL,
                    "<html><head><style>html,body{margin:0;height:100%}</style></head>"
                            + "<body></body></html>",
                    "text/html");
            createBrowser(URL, true /* useOSR */);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loaded.complete(null);
        }

        // Retry until the renderer accepts input and reports the menu.
        void startRightClicks() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                clickTimer_ = new Timer(100, event -> {
                    if (menuChecked.isDone()) {
                        clickTimer_.stop();
                    } else {
                        browser_.setFocus(true);
                        rightClick();
                    }
                });
                clickTimer_.setInitialDelay(0);
                clickTimer_.start();
            });
        }

        private void rightClick() {
            Component component = browser_.getUIComponent();
            long when = System.currentTimeMillis();
            MouseEvent pressed = new MouseEvent(component, MouseEvent.MOUSE_PRESSED, when,
                    InputEvent.BUTTON3_DOWN_MASK, X, Y, 1, true, MouseEvent.BUTTON3);
            MouseEvent released = new MouseEvent(component, MouseEvent.MOUSE_RELEASED, when, 0, X,
                    Y, 1, true, MouseEvent.BUTTON3);
            for (MouseListener listener : component.getMouseListeners()) {
                listener.mousePressed(pressed);
                listener.mouseReleased(released);
            }
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        void closeAndWait() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                if (clickTimer_ != null) clickTimer_.stop();
                terminateTest();
            });
            closed.get(10, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private static void checkParams(CefContextMenuParams params) {
        assertEquals(X, params.getXCoord());
        assertEquals(Y, params.getYCoord());
        assertTrue((params.getTypeFlags() & TypeFlags.CM_TYPEFLAG_PAGE) != 0);
        assertEquals(0, params.getTypeFlags() & TypeFlags.CM_TYPEFLAG_LINK);
        assertEquals(URL, params.getPageUrl());
        assertEquals("", params.getLinkUrl());
        assertEquals(MediaType.CM_MEDIATYPE_NONE, params.getMediaType());
        assertEquals("", params.getSelectionText());
        assertFalse(params.isEditable());
    }

    private static void checkModel(CefMenuModel model) {
        assertTrue(model.clear());
        assertEquals(0, model.getCount());

        assertTrue(model.addItem(1, "One"));
        assertTrue(model.addCheckItem(2, "Two"));
        assertTrue(model.addRadioItem(3, "Three", 7));
        assertTrue(model.addSeparator());
        CefMenuModel sub = model.addSubMenu(4, "Four");
        assertNotNull(sub);
        assertTrue(sub.addItem(5, "Five"));
        assertEquals(5, model.getCount());

        assertEquals(2, model.getIndexOf(3));
        assertEquals(2, model.getCommandIdAt(1));
        assertEquals("One", model.getLabel(1));
        assertEquals(MenuItemType.MENUITEMTYPE_CHECK, model.getType(2));
        assertEquals(MenuItemType.MENUITEMTYPE_SEPARATOR, model.getTypeAt(3));
        assertEquals(MenuItemType.MENUITEMTYPE_SUBMENU, model.getType(4));
        assertEquals(7, model.getGroupId(3));
        assertEquals(1, model.getSubMenu(4).getCount());
        assertEquals("Five", model.getSubMenuAt(4).getLabelAt(0));

        assertTrue(model.insertItemAt(0, 6, "Six"));
        assertEquals("Six", model.getLabelAt(0));
        assertEquals(1, model.getIndexOf(1));

        assertTrue(model.setLabel(1, "Uno"));
        assertEquals("Uno", model.getLabel(1));
        assertFalse(model.isChecked(2));
        assertTrue(model.setChecked(2, true));
        assertTrue(model.isChecked(2));
        assertTrue(model.setEnabled(1, false));
        assertFalse(model.isEnabled(1));
        assertTrue(model.setVisible(1, false));
        assertFalse(model.isVisible(1));

        assertFalse(model.hasAccelerator(1));
        assertTrue(model.setAccelerator(1, 'A', true, false, true));
        IntRef keyCode = new IntRef();
        BoolRef shift = new BoolRef();
        BoolRef ctrl = new BoolRef();
        BoolRef alt = new BoolRef();
        assertTrue(model.getAccelerator(1, keyCode, shift, ctrl, alt));
        assertEquals('A', keyCode.get());
        assertTrue(shift.get());
        assertFalse(ctrl.get());
        assertTrue(alt.get());
        assertTrue(model.removeAccelerator(1));
        assertFalse(model.hasAccelerator(1));

        assertTrue(model.remove(6));
        assertTrue(model.removeAt(0));
        // CEF documents -1 for a missing command but currently returns -2.
        assertTrue(model.getIndexOf(1) < 0);
        assertEquals(0, model.getIndexOf(2));
        assertEquals(4, model.getCount());
    }

    private static void checkModelByIndex(CefMenuModel model) {
        assertTrue(model.clear());
        assertTrue(model.insertSeparatorAt(0));
        assertTrue(model.insertCheckItemAt(0, 11, "Check"));
        assertTrue(model.insertRadioItemAt(1, 12, "Radio", 3));
        CefMenuModel sub = model.insertSubMenuAt(2, 13, "Sub");
        assertNotNull(sub);
        assertEquals(4, model.getCount());
        assertEquals(MenuItemType.MENUITEMTYPE_CHECK, model.getTypeAt(0));
        assertEquals(MenuItemType.MENUITEMTYPE_RADIO, model.getTypeAt(1));
        assertEquals(MenuItemType.MENUITEMTYPE_SUBMENU, model.getTypeAt(2));
        assertEquals(MenuItemType.MENUITEMTYPE_SEPARATOR, model.getTypeAt(3));

        assertTrue(model.setCommandIdAt(0, 21));
        assertEquals(21, model.getCommandIdAt(0));
        assertTrue(model.setLabelAt(0, "Checked"));
        assertEquals("Checked", model.getLabel(21));
        assertTrue(model.setCheckedAt(0, true));
        assertTrue(model.isCheckedAt(0));
        assertTrue(model.setEnabledAt(0, false));
        assertFalse(model.isEnabledAt(0));
        assertTrue(model.setVisibleAt(0, false));
        assertFalse(model.isVisibleAt(0));
        assertEquals(3, model.getGroupIdAt(1));
        assertTrue(model.setGroupIdAt(1, 4));
        assertEquals(4, model.getGroupId(12));

        assertFalse(model.hasAcceleratorAt(1));
        assertTrue(model.setAcceleratorAt(1, 'B', false, true, false));
        assertTrue(model.hasAccelerator(12));
        IntRef keyCode = new IntRef();
        BoolRef shift = new BoolRef();
        BoolRef ctrl = new BoolRef();
        BoolRef alt = new BoolRef();
        assertTrue(model.getAcceleratorAt(1, keyCode, shift, ctrl, alt));
        assertEquals('B', keyCode.get());
        assertFalse(shift.get());
        assertTrue(ctrl.get());
        assertFalse(alt.get());
        assertTrue(model.removeAcceleratorAt(1));
        assertFalse(model.hasAcceleratorAt(1));
    }

    @Test
    void rightClickProvidesParamsAndEditableModel() throws Exception {
        AtomicReference<ContextMenuFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new ContextMenuFrame()));
        try {
            frame.get().loaded.get(10, TimeUnit.SECONDS);
            frame.get().startRightClicks();
            frame.get().menuChecked.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            // Report assertion failures from the menu callback directly.
            if (e.getCause() instanceof Error) throw(Error) e.getCause();
            throw e;
        } finally {
            if (frame.get() != null) frame.get().closeAndWait();
        }
    }
}

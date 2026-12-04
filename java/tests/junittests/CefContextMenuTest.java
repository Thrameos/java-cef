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
import org.cef.handler.CefDisplayHandlerAdapter;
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
    private static final String FRAME_URL = "https://contextmenu.test/frame.html";

    private interface MenuCheck {
        void check(CefContextMenuParams params, CefMenuModel model);
    }

    private static final class ContextMenuFrame extends TestFrame {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> scriptDone = new CompletableFuture<>();
        final CompletableFuture<Void> menuChecked = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        private Timer clickTimer_;

        ContextMenuFrame(String body, MenuCheck check) {
            setAutoRequestFocus(false);
            setFocusableWindowState(false);
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if ("script-done".equals(title)) scriptDone.complete(null);
                }
            });
            client_.addContextMenuHandler(new CefContextMenuHandlerAdapter() {
                @Override
                public void onBeforeContextMenu(CefBrowser browser, CefFrame frame,
                        CefContextMenuParams params, CefMenuModel model) {
                    try {
                        if (menuChecked.isDone()) return;
                        check.check(params, model);
                        menuChecked.complete(null);
                    } catch (Throwable failure) {
                        menuChecked.completeExceptionally(failure);
                    } finally {
                        // An empty model suppresses the native menu.
                        model.clear();
                    }
                }
            });
            addResource(URL,
                    "<html><head><meta charset='utf-8'>"
                            + "<style>html,body{margin:0;height:100%}</style></head>"
                            + "<body>" + body + "</body></html>",
                    "text/html");
            addResource(FRAME_URL,
                    "<html><head><meta charset='utf-8'></head><body>frame</body></html>",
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

    // Right-clicks the page and runs the check from onBeforeContextMenu().
    private static void rightClick(String body, String script, MenuCheck check) throws Exception {
        AtomicReference<ContextMenuFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new ContextMenuFrame(body, check)));
        try {
            frame.get().loaded.get(10, TimeUnit.SECONDS);
            if (script != null) {
                // Run the script before the right-click.
                frame.get().browser_.executeJavaScript(
                        script + "document.title='script-done';", URL, 0);
                frame.get().scriptDone.get(10, TimeUnit.SECONDS);
            }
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

    @Test
    void rightClickProvidesParamsAndEditableModel() throws Exception {
        rightClick("", null, (params, model) -> {
            checkParams(params);
            checkModel(model);
            checkModelByIndex(model);
        });
    }

    private static final String LINK_URL = "https://contextmenu.test/link.html";
    // A 4x4 red PNG.
    private static final String PNG_URL = "data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAYAAACp8Z5+AAAAEklEQVR4nGP4z8DwHxkzkC4AADxAH+HggXe0"
            + "AAAAAElFTkSuQmCC";

    private static boolean hasFlag(int flags, int flag) {
        return (flags & flag) != 0;
    }

    @Test
    void rightClickOnLink() throws Exception {
        rightClick("<a href='" + LINK_URL + "' style='display:block;height:100%'>link</a>", null,
                (params, model) -> {
                    assertTrue(hasFlag(params.getTypeFlags(), TypeFlags.CM_TYPEFLAG_LINK));
                    assertEquals(LINK_URL, params.getLinkUrl());
                    assertEquals(LINK_URL, params.getUnfilteredLinkUrl());
                    assertEquals("", params.getSourceUrl());
                    assertFalse(params.hasImageContents());
                    assertEquals(URL, params.getFrameUrl());
                    assertEquals("UTF-8", params.getFrameCharset());
                });
    }

    @Test
    void rightClickOnImage() throws Exception {
        rightClick("<img src='" + PNG_URL + "' style='width:200px;height:200px'>", null,
                (params, model) -> {
                    assertTrue(hasFlag(params.getTypeFlags(), TypeFlags.CM_TYPEFLAG_MEDIA));
                    assertFalse(hasFlag(params.getTypeFlags(), TypeFlags.CM_TYPEFLAG_LINK));
                    assertEquals(MediaType.CM_MEDIATYPE_IMAGE, params.getMediaType());
                    assertEquals(PNG_URL, params.getSourceUrl());
                    assertTrue(params.hasImageContents());
                    assertFalse(hasFlag(params.getMediaStateFlags(),
                            CefContextMenuParams.MediaStateFlags.CM_MEDIAFLAG_ERROR));
                });
    }

    @Test
    void rightClickOnSelection() throws Exception {
        rightClick("<p style='font-size:60px;margin:0'>Selected words</p>",
                "getSelection().selectAllChildren(document.body);", (params, model) -> {
                    assertTrue(hasFlag(params.getTypeFlags(), TypeFlags.CM_TYPEFLAG_SELECTION));
                    assertEquals("Selected words", params.getSelectionText());
                    assertFalse(params.isEditable());
                    assertTrue(hasFlag(params.getEditStateFlags(),
                            CefContextMenuParams.EditStateFlags.CM_EDITFLAG_CAN_COPY));
                    assertFalse(hasFlag(params.getEditStateFlags(),
                            CefContextMenuParams.EditStateFlags.CM_EDITFLAG_CAN_CUT));
                });
    }

    @Test
    void rightClickOnEditableText() throws Exception {
        // Large text, so the click lands on the selected text.
        rightClick("<textarea id='t' style='width:400px;height:200px;font-size:60px'>"
                        + "Edit me</textarea>",
                "t.focus();t.select();", (params, model) -> {
                    assertTrue(hasFlag(params.getTypeFlags(), TypeFlags.CM_TYPEFLAG_EDITABLE));
                    assertTrue(params.isEditable());
                    assertEquals("Edit me", params.getSelectionText());
                    int editFlags = params.getEditStateFlags();
                    assertTrue(hasFlag(
                            editFlags, CefContextMenuParams.EditStateFlags.CM_EDITFLAG_CAN_CUT));
                    assertTrue(hasFlag(
                            editFlags, CefContextMenuParams.EditStateFlags.CM_EDITFLAG_CAN_DELETE));
                });
    }

    @Test
    void rightClickInSubframe() throws Exception {
        rightClick("<iframe src='" + FRAME_URL
                        + "' style='border:0;width:300px;height:200px'></iframe>",
                null, (params, model) -> {
                    assertEquals(URL, params.getPageUrl());
                    assertEquals(FRAME_URL, params.getFrameUrl());
                    assertEquals("UTF-8", params.getFrameCharset());
                });
    }
}

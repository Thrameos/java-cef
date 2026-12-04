// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefJSDialogCallback;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefJSDialogHandler;
import org.cef.handler.CefJSDialogHandler.JSDialogType;
import org.cef.misc.BoolRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;
import javax.swing.Timer;

// Test CefJSDialogHandler and CefJSDialogCallback with alert(), confirm(),
// prompt() and onbeforeunload dialogs in an OSR browser.
@ExtendWith(TestSetupExtension.class)
class JSDialogHandlerTest {
    private static final String START_URL = "https://jsdialog.test/start.html";
    private static final String END_URL = "https://jsdialog.test/end.html";
    private static final long TIMEOUT_SECONDS = 10;

    // A dialog reported to onJSDialog() or onBeforeUnloadDialog().
    private static final class Dialog {
        JSDialogType type;
        String originUrl;
        String messageText;
        String defaultPromptText;
        boolean suppressMessage;
        boolean isReload;
    }

    // Decides how to handle a dialog. Returns the onJSDialog() result.
    private interface Responder {
        boolean respond(Dialog dialog, CefJSDialogCallback callback, BoolRef suppressMessage);
    }

    private static final class DialogFrame extends TestFrame {
        // The query string of the first END_URL load.
        final CompletableFuture<String> result = new CompletableFuture<>();
        final CompletableFuture<Void> clicked = new CompletableFuture<>();
        final CompletableFuture<Void> reloaded = new CompletableFuture<>();
        final CompletableFuture<Void> dialogClosed = new CompletableFuture<>();
        // The URL reported by the page after a canceled navigation.
        final CompletableFuture<String> stayed = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        // Callback names in the order they were received.
        final List<String> events = new ArrayList<>();
        final List<Dialog> dialogs = new ArrayList<>();
        private int startLoads_ = 0;
        private Timer clickTimer_;

        DialogFrame(String script, Responder responder) {
            client_.addJSDialogHandler(new CefJSDialogHandler() {
                @Override
                public boolean onJSDialog(CefBrowser browser, String originUrl,
                        JSDialogType dialogType, String messageText, String defaultPromptText,
                        CefJSDialogCallback callback, BoolRef suppressMessage) {
                    Dialog dialog = new Dialog();
                    dialog.type = dialogType;
                    dialog.originUrl = originUrl;
                    dialog.messageText = messageText;
                    dialog.defaultPromptText = defaultPromptText;
                    dialog.suppressMessage = suppressMessage.get();
                    record("onJSDialog", dialog);
                    return responder.respond(dialog, callback, suppressMessage);
                }

                @Override
                public boolean onBeforeUnloadDialog(CefBrowser browser, String messageText,
                        boolean isReload, CefJSDialogCallback callback) {
                    Dialog dialog = new Dialog();
                    dialog.messageText = messageText;
                    dialog.isReload = isReload;
                    record("onBeforeUnloadDialog", dialog);
                    return responder.respond(dialog, callback, null);
                }

                @Override
                public void onResetDialogState(CefBrowser browser) {
                    record("onResetDialogState", null);
                }

                @Override
                public void onDialogClosed(CefBrowser browser) {
                    record("onDialogClosed", null);
                }
            });
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if ("clicked".equals(title)) clicked.complete(null);
                    if (title.startsWith("stayed:")) stayed.complete(title.substring(7));
                }
            });
            addResource(START_URL,
                    "<html><head><style>html,body{margin:0;height:100%}</style></head>"
                            + "<body onclick=\"document.title='clicked'\">START<script>" + script
                            + "</script></body></html>",
                    "text/html");
            addResource(END_URL, "<html><body>END</body></html>", "text/html");
            createBrowser(START_URL, true /* useOSR */);
        }

        private synchronized void record(String event, Dialog dialog) {
            events.add(event);
            if (dialog != null) dialogs.add(dialog);
            if (event.equals("onDialogClosed")) dialogClosed.complete(null);
        }

        synchronized List<String> events() {
            return new ArrayList<>(events);
        }

        synchronized List<Dialog> dialogs() {
            return new ArrayList<>(dialogs);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (!frame.isMain()) return;
            String url = frame.getURL();
            if (url.startsWith(END_URL)) {
                result.complete(url.substring(END_URL.length()));
            } else if (url.equals(START_URL)) {
                synchronized (this) {
                    if (++startLoads_ == 2) reloaded.complete(null);
                }
            }
        }

        // Left-click the page until it reports the click, which gives the page
        // the user activation that onbeforeunload dialogs require.
        void clickUntilActivated() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                clickTimer_ = new Timer(100, event -> {
                    if (clicked.isDone()) {
                        clickTimer_.stop();
                    } else {
                        browser_.setFocus(true);
                        click();
                    }
                });
                clickTimer_.setInitialDelay(0);
                clickTimer_.start();
            });
            clicked.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        private void click() {
            Component component = browser_.getUIComponent();
            long when = System.currentTimeMillis();
            MouseEvent pressed = new MouseEvent(component, MouseEvent.MOUSE_PRESSED, when,
                    InputEvent.BUTTON1_DOWN_MASK, 50, 40, 1, false, MouseEvent.BUTTON1);
            MouseEvent released = new MouseEvent(component, MouseEvent.MOUSE_RELEASED, when, 0, 50,
                    40, 1, false, MouseEvent.BUTTON1);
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
            closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private static DialogFrame open(String script, Responder responder) throws Exception {
        AtomicReference<DialogFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DialogFrame(script, responder)));
        return frame.get();
    }

    // Runs the script, which navigates to END_URL with a query, and returns the
    // query once the browser has closed.
    private static String runToEnd(DialogFrame frame) throws Exception {
        try {
            return frame.result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            frame.closeAndWait();
        }
    }

    private static Responder continueWith(boolean success, String userInput) {
        return (dialog, callback, suppressMessage) -> {
            callback.Continue(success, userInput);
            return true;
        };
    }

    // Continues after the handler has returned, from another thread.
    private static Responder continueLaterWith(boolean success, String userInput) {
        return (dialog, callback, suppressMessage) -> {
            CompletableFuture.runAsync(() -> callback.Continue(success, userInput));
            return true;
        };
    }

    private static void assertDialog(
            Dialog dialog, JSDialogType type, String messageText, String defaultPromptText) {
        assertEquals(type, dialog.type);
        assertEquals(START_URL, dialog.originUrl);
        assertEquals(messageText, dialog.messageText);
        assertEquals(defaultPromptText, dialog.defaultPromptText);
        assertFalse(dialog.suppressMessage);
    }

    private static final String ALERT_SCRIPT =
            "alert('My alert message');document.location='" + END_URL + "?done';";
    private static final String CONFIRM_SCRIPT = "var r=confirm('My confirm message');"
            + "document.location='" + END_URL + "?'+r;";
    private static final String PROMPT_SCRIPT = "var r=prompt('My prompt message','my default');"
            + "document.location='" + END_URL + "?'+encodeURIComponent(r);";

    @Test
    void alertContinue() throws Exception {
        DialogFrame frame = open(ALERT_SCRIPT, continueWith(true, null));
        assertEquals("?done", runToEnd(frame));
        assertEquals(1, frame.dialogs().size());
        assertDialog(
                frame.dialogs().get(0), JSDialogType.JSDIALOGTYPE_ALERT, "My alert message", "");
        List<String> events = frame.events();
        assertEquals("onJSDialog", events.get(0));
        assertEquals("onDialogClosed", events.get(1));
        assertTrue(events.contains("onResetDialogState"), events.toString());
    }

    @Test
    void alertSuppressed() throws Exception {
        DialogFrame frame = open(ALERT_SCRIPT, (dialog, callback, suppressMessage) -> {
            suppressMessage.set(true);
            return false;
        });
        assertEquals("?done", runToEnd(frame));
        assertEquals(1, frame.dialogs().size());
        // A suppressed dialog is never shown, so it is never closed.
        List<String> events = frame.events();
        assertEquals("onJSDialog", events.get(0));
        assertFalse(events.contains("onDialogClosed"), events.toString());
        assertTrue(events.contains("onResetDialogState"), events.toString());
    }

    @Test
    void confirmContinueOk() throws Exception {
        DialogFrame frame = open(CONFIRM_SCRIPT, continueWith(true, null));
        assertEquals("?true", runToEnd(frame));
        assertDialog(frame.dialogs().get(0), JSDialogType.JSDIALOGTYPE_CONFIRM,
                "My confirm message", "");
        assertTrue(frame.events().contains("onDialogClosed"));
    }

    @Test
    void confirmContinueCancel() throws Exception {
        DialogFrame frame = open(CONFIRM_SCRIPT, continueWith(false, null));
        assertEquals("?false", runToEnd(frame));
        assertTrue(frame.events().contains("onDialogClosed"));
    }

    @Test
    void confirmContinueLater() throws Exception {
        DialogFrame frame = open(CONFIRM_SCRIPT, continueLaterWith(true, null));
        assertEquals("?true", runToEnd(frame));
        assertTrue(frame.events().contains("onDialogClosed"));
    }

    @Test
    void confirmSuppressed() throws Exception {
        DialogFrame frame = open(CONFIRM_SCRIPT, (dialog, callback, suppressMessage) -> {
            suppressMessage.set(true);
            return false;
        });
        // A suppressed confirm() returns false.
        assertEquals("?false", runToEnd(frame));
        assertFalse(frame.events().contains("onDialogClosed"));
    }

    @Test
    void promptContinueWithInput() throws Exception {
        DialogFrame frame = open(PROMPT_SCRIPT, continueWith(true, "My input \u00e9"));
        assertEquals("?My%20input%20%C3%A9", runToEnd(frame));
        assertDialog(frame.dialogs().get(0), JSDialogType.JSDIALOGTYPE_PROMPT, "My prompt message",
                "my default");
    }

    @Test
    void promptCancel() throws Exception {
        // A canceled prompt() returns null, whatever the input.
        DialogFrame frame = open(PROMPT_SCRIPT, continueWith(false, "ignored"));
        assertEquals("?null", runToEnd(frame));
    }

    private static final String BEFORE_UNLOAD_SCRIPT =
            "window.onbeforeunload=function(){return 'My unload message';};";

    @Test
    void beforeUnloadOnNavigation() throws Exception {
        DialogFrame frame = open(BEFORE_UNLOAD_SCRIPT, continueWith(true, null));
        try {
            frame.clickUntilActivated();
            frame.browser_.loadURL(END_URL + "?navigated");
            assertEquals("?navigated", frame.result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        } finally {
            frame.closeAndWait();
        }
        List<Dialog> dialogs = frame.dialogs();
        assertEquals(1, dialogs.size());
        // The message is not configurable from JavaScript.
        assertEquals("Is it OK to leave/reload this page?", dialogs.get(0).messageText);
        assertFalse(dialogs.get(0).isReload);
        List<String> events = frame.events();
        assertEquals("onBeforeUnloadDialog", events.get(0));
        assertTrue(events.contains("onDialogClosed"), events.toString());
    }

    @Test
    void beforeUnloadOnReload() throws Exception {
        DialogFrame frame = open(BEFORE_UNLOAD_SCRIPT, continueWith(true, null));
        try {
            frame.clickUntilActivated();
            frame.browser_.reload();
            frame.reloaded.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            frame.closeAndWait();
        }
        List<Dialog> dialogs = frame.dialogs();
        assertEquals(1, dialogs.size());
        assertTrue(dialogs.get(0).isReload);
    }

    @Test
    void beforeUnloadCanceled() throws Exception {
        // Cancel the first dialog only, so that closing the browser later
        // isn't canceled too.
        AtomicBoolean first = new AtomicBoolean(true);
        DialogFrame frame = open(BEFORE_UNLOAD_SCRIPT, (dialog, callback, suppressMessage) -> {
            callback.Continue(!first.getAndSet(false), null);
            return true;
        });
        try {
            frame.clickUntilActivated();
            frame.browser_.loadURL(END_URL + "?navigated");
            frame.dialogClosed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            // Canceling the dialog cancels the navigation, so the page that
            // showed the dialog is still loaded.
            frame.browser_.executeJavaScript(
                    "document.title='stayed:'+location.href;", START_URL, 0);
            assertEquals(START_URL, frame.stayed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertFalse(frame.result.isDone());
        } finally {
            frame.closeAndWait();
        }
        assertEquals("onBeforeUnloadDialog", frame.events().get(0));
    }
}

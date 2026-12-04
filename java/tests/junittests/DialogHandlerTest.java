// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefFileDialogCallback;
import org.cef.handler.CefDialogHandler;
import org.cef.handler.CefDialogHandler.FileDialogMode;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Vector;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;
import javax.swing.Timer;

// Test CefDialogHandler, CefFileDialogCallback and CefBrowser.runFileDialog()
// in an OSR browser.
@ExtendWith(TestSetupExtension.class)
class DialogHandlerTest {
    private static final String URL = "https://dialog.test/page.html";
    private static final long TIMEOUT_SECONDS = 10;
    private static final String TITLE = "Test Title";
    private static final String DEFAULT_PATH = "Test File Name";
    private static final List<String> FILTERS = Arrays.asList("image/*", ".js", ".css");

    // The arguments of an onFileDialog() call.
    private static final class Request {
        FileDialogMode mode;
        String title;
        String defaultFilePath;
        List<String> acceptFilters;
        List<String> acceptExtensions;
        List<String> acceptDescriptions;
    }

    // Decides how to handle a file dialog. Returns the onFileDialog() result.
    private interface Responder {
        boolean respond(Request request, CefFileDialogCallback callback);
    }

    private static final class DialogFrame extends TestFrame {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<String> titleResult = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        private final List<Request> requests_ = new ArrayList<>();
        private Timer clickTimer_;

        DialogFrame(String body, Responder responder) {
            client_.addDialogHandler(new CefDialogHandler() {
                @Override
                public boolean onFileDialog(CefBrowser browser, FileDialogMode mode, String title,
                        String defaultFilePath, Vector<String> acceptFilters,
                        Vector<String> acceptExtensions, Vector<String> acceptDescriptions,
                        CefFileDialogCallback callback) {
                    Request request = new Request();
                    request.mode = mode;
                    request.title = title;
                    request.defaultFilePath = defaultFilePath;
                    request.acceptFilters = new ArrayList<>(acceptFilters);
                    request.acceptExtensions = new ArrayList<>(acceptExtensions);
                    request.acceptDescriptions = new ArrayList<>(acceptDescriptions);
                    synchronized (DialogFrame.this) {
                        requests_.add(request);
                    }
                    return responder.respond(request, callback);
                }
            });
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (title.startsWith("result:")) titleResult.complete(title.substring(7));
                }
            });
            addResource(URL,
                    "<html><head><style>html,body{margin:0;height:100%}</style></head>"
                            + "<body>" + body + "</body></html>",
                    "text/html");
            createBrowser(URL, true /* useOSR */);
        }

        synchronized List<Request> requests() {
            return new ArrayList<>(requests_);
        }

        @Override
        public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
            if (frame.isMain()) loaded.complete(null);
        }

        // Runs a file dialog and returns the paths passed to the callback.
        List<String> runFileDialog(FileDialogMode mode, String title, String defaultFilePath,
                List<String> acceptFilters) throws Exception {
            loaded.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            CompletableFuture<List<String>> dismissed = new CompletableFuture<>();
            browser_.runFileDialog(mode, title, defaultFilePath, new Vector<>(acceptFilters), 0,
                    filePaths -> dismissed.complete(new ArrayList<>(filePaths)));
            return dismissed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        // Left-click the page until a file dialog is requested.
        void clickUntilDialog() throws Exception {
            loaded.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> {
                clickTimer_ = new Timer(100, event -> {
                    if (!requests().isEmpty()) {
                        clickTimer_.stop();
                    } else {
                        browser_.setFocus(true);
                        click();
                    }
                });
                clickTimer_.setInitialDelay(0);
                clickTimer_.start();
            });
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

    private static DialogFrame open(String body, Responder responder) throws Exception {
        AtomicReference<DialogFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DialogFrame(body, responder)));
        return frame.get();
    }

    private static Responder continueWith(List<String> paths) {
        return (request, callback) -> {
            callback.Continue(new Vector<>(paths));
            return true;
        };
    }

    // Continues after the handler has returned, from another thread.
    private static Responder continueLaterWith(List<String> paths) {
        return (request, callback) -> {
            CompletableFuture.runAsync(() -> callback.Continue(new Vector<>(paths)));
            return true;
        };
    }

    private static Responder cancel() {
        return (request, callback) -> {
            callback.Cancel();
            return true;
        };
    }

    // Runs a dialog with the default arguments and checks the single request.
    private static List<String> runDefaultDialog(FileDialogMode mode, Responder responder)
            throws Exception {
        DialogFrame frame = open("", responder);
        List<String> result;
        try {
            result = frame.runFileDialog(mode, TITLE, DEFAULT_PATH, FILTERS);
        } finally {
            frame.closeAndWait();
        }
        List<Request> requests = frame.requests();
        assertEquals(1, requests.size());
        Request request = requests.get(0);
        assertEquals(mode, request.mode);
        assertEquals(TITLE, request.title);
        assertEquals(DEFAULT_PATH, request.defaultFilePath);
        assertEquals(FILTERS, request.acceptFilters);
        // MIME types are not expanded before the handler is called.
        assertEquals(Arrays.asList("", ".js", ".css"), request.acceptExtensions);
        assertEquals(Arrays.asList("", "", ""), request.acceptDescriptions);
        return result;
    }

    private static final List<String> ONE_PATH = Arrays.asList("/path/to/file1.txt");
    private static final List<String> TWO_PATHS =
            Arrays.asList("/path/to/file1.txt", "/path/to/file2.txt");

    @Test
    void openContinue() throws Exception {
        assertEquals(ONE_PATH,
                runDefaultDialog(FileDialogMode.FILE_DIALOG_OPEN, continueWith(ONE_PATH)));
    }

    @Test
    void openContinueLater() throws Exception {
        assertEquals(ONE_PATH,
                runDefaultDialog(FileDialogMode.FILE_DIALOG_OPEN, continueLaterWith(ONE_PATH)));
    }

    @Test
    void openCancel() throws Exception {
        assertEquals(Collections.emptyList(),
                runDefaultDialog(FileDialogMode.FILE_DIALOG_OPEN, cancel()));
    }

    @Test
    void openMultipleContinue() throws Exception {
        assertEquals(TWO_PATHS,
                runDefaultDialog(
                        FileDialogMode.FILE_DIALOG_OPEN_MULTIPLE, continueWith(TWO_PATHS)));
    }

    @Test
    void openFolderContinue() throws Exception {
        List<String> folder = Arrays.asList("/path/to/folder");
        assertEquals(folder,
                runDefaultDialog(FileDialogMode.FILE_DIALOG_OPEN_FOLDER, continueWith(folder)));
    }

    @Test
    void saveContinue() throws Exception {
        assertEquals(ONE_PATH,
                runDefaultDialog(FileDialogMode.FILE_DIALOG_SAVE, continueWith(ONE_PATH)));
    }

    @Test
    void saveCancelLater() throws Exception {
        assertEquals(Collections.emptyList(),
                runDefaultDialog(FileDialogMode.FILE_DIALOG_SAVE, (request, callback) -> {
                    CompletableFuture.runAsync(callback::Cancel);
                    return true;
                }));
    }

    @Test
    void emptyArguments() throws Exception {
        DialogFrame frame = open("", continueWith(ONE_PATH));
        try {
            assertEquals(ONE_PATH,
                    frame.runFileDialog(
                            FileDialogMode.FILE_DIALOG_OPEN, "", "", Collections.emptyList()));
        } finally {
            frame.closeAndWait();
        }
        Request request = frame.requests().get(0);
        assertEquals("", request.title);
        assertEquals("", request.defaultFilePath);
        assertTrue(request.acceptFilters.isEmpty());
        assertTrue(request.acceptExtensions.isEmpty());
        assertTrue(request.acceptDescriptions.isEmpty());
    }

    @Test
    void defaultDialogRequestedAgainWithExpandedTypes() throws Exception {
        // Returning false from the first call makes CEF run its default dialog,
        // which calls the handler again with MIME types expanded.
        DialogFrame frame = open("", (request, callback) -> {
            if (request.acceptExtensions.get(0).isEmpty()) return false;
            callback.Continue(new Vector<>(ONE_PATH));
            return true;
        });
        try {
            assertEquals(ONE_PATH,
                    frame.runFileDialog(
                            FileDialogMode.FILE_DIALOG_OPEN, TITLE, DEFAULT_PATH, FILTERS));
        } finally {
            frame.closeAndWait();
        }
        List<Request> requests = frame.requests();
        assertEquals(2, requests.size());
        Request request = requests.get(1);
        assertEquals(FILTERS, request.acceptFilters);
        assertTrue(request.acceptExtensions.get(0).contains(".png"),
                request.acceptExtensions.toString());
        assertFalse(request.acceptDescriptions.get(0).isEmpty());
        assertEquals(".js", request.acceptExtensions.get(1));
        assertEquals("", request.acceptDescriptions.get(1));
        assertEquals(".css", request.acceptExtensions.get(2));
        assertEquals("", request.acceptDescriptions.get(2));
    }

    @Test
    void fileInputReceivesSelectedFile() throws Exception {
        Path file = Files.createTempFile("jcef-dialog-test", ".txt");
        try {
            DialogFrame frame = open("<input type='file' id='f' accept='.txt'"
                            + " onchange=\"document.title='result:'+this.files[0].name\">"
                            + "<script>document.body.onclick=function(e){"
                            + "if(e.target!==f)f.click();};</script>",
                    continueWith(Arrays.asList(file.toString())));
            String result;
            try {
                frame.clickUntilDialog();
                result = frame.titleResult.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } finally {
                frame.closeAndWait();
            }
            assertEquals(file.getFileName().toString(), result);
            Request request = frame.requests().get(0);
            assertEquals(FileDialogMode.FILE_DIALOG_OPEN, request.mode);
            assertEquals(Arrays.asList(".txt"), request.acceptFilters);
        } finally {
            Files.deleteIfExists(file);
        }
    }
}

// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefBeforeDownloadCallback;
import org.cef.callback.CefCallback;
import org.cef.callback.CefDownloadItem;
import org.cef.callback.CefDownloadItemCallback;
import org.cef.handler.CefDownloadHandlerAdapter;
import org.cef.handler.CefResourceHandler;
import org.cef.handler.CefResourceHandlerAdapter;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import javax.swing.SwingUtilities;

@ExtendWith(TestSetupExtension.class)
class DownloadHandlerTest {
    private static final String URL = "https://download.test/file.bin";
    private static final String CONTENT = "download content";
    private static final String MIME_TYPE = "application/octet-stream";
    private static final String DISPOSITION = "attachment; filename=\"file.bin\"";
    // Allowed difference between CEF's and Java's clocks, which can have a
    // coarse granularity on Windows.
    private static final long CLOCK_SLACK_MS = 5000;

    @Test
    void forwardsWithoutJavaBrowser() throws Exception {
        SwingUtilities.invokeAndWait(() -> checkDispatch(null));
    }

    @Test
    void preservesJavaBrowser() throws Exception {
        CefBrowser browser = (CefBrowser) Proxy.newProxyInstance(CefBrowser.class.getClassLoader(),
                new Class<?>[] {CefBrowser.class}, (proxy, method, args) -> {
                    throw new AssertionError("Unexpected browser call: " + method.getName());
                });
        SwingUtilities.invokeAndWait(() -> checkDispatch(browser));
    }

    private void checkDispatch(CefBrowser browser) {
        CefClient client = CefApp.getInstance().createClient();
        List<String> calls = new ArrayList<>();
        AtomicBoolean handled = new AtomicBoolean(true);
        CefDownloadItem item =
                (CefDownloadItem) Proxy.newProxyInstance(CefDownloadItem.class.getClassLoader(),
                        new Class<?>[] {CefDownloadItem.class}, (proxy, method, args) -> {
                            if (method.getName().equals("getId")) return 42;
                            throw new AssertionError("Unexpected item call: " + method.getName());
                        });
        CefBeforeDownloadCallback before = (path, dialog) -> {
            assertEquals("download.bin", path);
            assertFalse(dialog);
            calls.add("continue");
        };
        CefDownloadItemCallback update = new CefDownloadItemCallback() {
            @Override
            public void cancel() {
                calls.add("cancel");
            }
            @Override
            public void pause() {
                calls.add("pause");
            }
            @Override
            public void resume() {
                calls.add("resume");
            }
        };
        try {
            assertFalse(client.onBeforeDownload(browser, item, "download.bin", before));
            client.onDownloadUpdated(browser, item, update);
            assertTrue(calls.isEmpty());
            client.addDownloadHandler(new CefDownloadHandlerAdapter() {
                @Override
                public boolean onBeforeDownload(CefBrowser actual, CefDownloadItem download,
                        String name, CefBeforeDownloadCallback callback) {
                    assertSame(browser, actual);
                    assertSame(item, download);
                    assertEquals(42, download.getId());
                    assertEquals("download.bin", name);
                    assertSame(before, callback);
                    calls.add("before");
                    if (handled.get()) callback.Continue(name, false);
                    return handled.get();
                }
                @Override
                public void onDownloadUpdated(CefBrowser actual, CefDownloadItem download,
                        CefDownloadItemCallback callback) {
                    assertSame(browser, actual);
                    assertSame(item, download);
                    assertEquals(42, download.getId());
                    assertSame(update, callback);
                    calls.add("update");
                    callback.pause();
                    callback.resume();
                    callback.cancel();
                }
            });
            assertTrue(client.onBeforeDownload(browser, item, "download.bin", before));
            handled.set(false);
            assertFalse(client.onBeforeDownload(browser, item, "download.bin", before));
            client.onDownloadUpdated(browser, item, update);
            List<String> expected = Arrays.asList(
                    "before", "continue", "before", "update", "pause", "resume", "cancel");
            assertEquals(expected, calls);
            client.removeDownloadHandler();
            assertFalse(client.onBeforeDownload(browser, item, "download.bin", before));
            client.onDownloadUpdated(browser, item, update);
            assertEquals(expected, calls);
        } finally {
            client.dispose();
        }
    }

    // Serves a response that stalls after |head| until the request is canceled.
    private static final class StalledResourceHandler extends CefResourceHandlerAdapter {
        private final byte[] head_;
        private final int length_;
        private boolean sent_ = false;
        private CefCallback pending_ = null;
        final AtomicInteger requests = new AtomicInteger();

        StalledResourceHandler(byte[] head, int length) {
            head_ = head;
            length_ = length;
        }

        @Override
        public boolean processRequest(CefRequest request, CefCallback callback) {
            requests.incrementAndGet();
            callback.Continue();
            return true;
        }

        @Override
        public void getResponseHeaders(
                CefResponse response, IntRef responseLength, StringRef redirectUrl) {
            responseLength.set(length_);
            response.setMimeType(MIME_TYPE);
            response.setStatus(200);
            HashMap<String, String> headers = new HashMap<>();
            response.getHeaderMap(headers);
            headers.put("Content-Disposition", DISPOSITION);
            response.setHeaderMap(headers);
        }

        @Override
        public boolean readResponse(
                byte[] dataOut, int bytesToRead, IntRef bytesRead, CefCallback callback) {
            if (sent_) {
                // Defer the rest of the body until the request is canceled.
                pending_ = callback;
                bytesRead.set(0);
                return true;
            }
            System.arraycopy(head_, 0, dataOut, 0, head_.length);
            bytesRead.set(head_.length);
            sent_ = true;
            return true;
        }

        @Override
        public void cancel() {
            release();
        }

        synchronized void release() {
            if (pending_ != null) pending_.cancel();
            pending_ = null;
        }
    }

    private static final class DownloadFrame extends TestFrame {
        final CompletableFuture<List<String>> before = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        final AtomicInteger id = new AtomicInteger();
        final AtomicBoolean inconsistentUpdate = new AtomicBoolean();
        final AtomicReference<String> lastUpdate = new AtomicReference<>("none");
        private final CefResourceHandler stalled_;

        DownloadFrame(Path target, CefResourceHandler stalled, CefDownloadHandlerAdapter updates) {
            stalled_ = stalled;
            HashMap<String, String> headers = new HashMap<>();
            headers.put("Content-Disposition", DISPOSITION);
            if (stalled == null) addResource(URL, CONTENT, MIME_TYPE, headers);
            client_.addDownloadHandler(new CefDownloadHandlerAdapter() {
                @Override
                public boolean onBeforeDownload(CefBrowser browser, CefDownloadItem item,
                        String suggestedName, CefBeforeDownloadCallback callback) {
                    id.set(item.getId());
                    before.complete(Arrays.asList(item.getURL(), suggestedName, item.getMimeType(),
                            item.getContentDisposition()));
                    callback.Continue(target.toString(), false);
                    return true;
                }

                @Override
                public void onDownloadUpdated(CefBrowser browser, CefDownloadItem item,
                        CefDownloadItemCallback callback) {
                    lastUpdate.set("inProgress=" + item.isInProgress()
                            + " complete=" + item.isComplete() + " canceled=" + item.isCanceled()
                            + " received=" + item.getReceivedBytes());
                    // Chromium may report the new item before onBeforeDownload.
                    if (!before.isDone()) return;
                    if (!item.isValid() || item.getId() != id.get()) {
                        inconsistentUpdate.set(true);
                        return;
                    }
                    updates.onDownloadUpdated(browser, item, callback);
                }
            });
            createBrowser(URL, true /* useOSR */);
        }

        @Override
        public CefResourceHandler getResourceHandler(
                CefBrowser browser, CefFrame frame, CefRequest request) {
            if (stalled_ != null && request.getURL().equals(URL)) return stalled_;
            return super.getResourceHandler(browser, frame, request);
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        void closeAndWait() throws Exception {
            SwingUtilities.invokeAndWait(this::terminateTest);
            closed.get(10, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private static <T> T runDownload(Path target, CefResourceHandler stalled,
            CompletableFuture<T> result, CefDownloadHandlerAdapter updates) throws Exception {
        AtomicReference<DownloadFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new DownloadFrame(target, stalled, updates)));
        try {
            assertEquals(Arrays.asList(URL, "file.bin", MIME_TYPE, DISPOSITION),
                    frame.get().before.get(10, TimeUnit.SECONDS));
            T value;
            try {
                value = result.get(10, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                throw new AssertionError("Last update: " + frame.get().lastUpdate.get(), e);
            }
            // Updates use a valid item with the id seen in onBeforeDownload.
            assertFalse(frame.get().inconsistentUpdate.get());
            return value;
        } finally {
            frame.get().closeAndWait();
        }
    }

    @Test
    void downloadCompletesToChosenPath() throws Exception {
        Path dir = Files.createTempDirectory("jcef-download");
        Path target = dir.resolve("saved.bin");
        CompletableFuture<List<Object>> complete = new CompletableFuture<>();
        AtomicReference<Date> startTime = new AtomicReference<>();
        AtomicReference<Date> endTime = new AtomicReference<>();
        long before = System.currentTimeMillis() - CLOCK_SLACK_MS;
        try {
            List<Object> state =
                    runDownload(target, null, complete, new CefDownloadHandlerAdapter() {
                        @Override
                        public void onDownloadUpdated(CefBrowser browser, CefDownloadItem item,
                                CefDownloadItemCallback callback) {
                            if (!item.isComplete()) return;
                            startTime.set(item.getStartTime());
                            endTime.set(item.getEndTime());
                            complete.complete(Arrays.asList(item.getFullPath(),
                                    item.getReceivedBytes(), item.getTotalBytes(),
                                    item.getPercentComplete(), item.isInProgress(),
                                    item.isCanceled(), item.getSuggestedFileName()));
                        }
                    });
            long after = System.currentTimeMillis() + CLOCK_SLACK_MS;
            long length = CONTENT.length();
            // Chromium only suggests a file name from a download attribute, not
            // from the Content-Disposition header.
            assertEquals(
                    Arrays.asList(target.toString(), length, length, 100, false, false, ""), state);
            // The download started and ended during the test.
            assertNotNull(startTime.get());
            assertNotNull(endTime.get());
            assertTrue(before <= startTime.get().getTime(), startTime.get().toString());
            assertTrue(startTime.get().getTime() <= endTime.get().getTime());
            assertTrue(endTime.get().getTime() <= after, endTime.get().toString());
            assertEquals(CONTENT, new String(Files.readAllBytes(target), StandardCharsets.UTF_8));
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    void cancelStopsInProgressDownload() throws Exception {
        Path dir = Files.createTempDirectory("jcef-download");
        Path target = dir.resolve("saved.bin");
        byte[] head = CONTENT.getBytes(StandardCharsets.UTF_8);
        CompletableFuture<List<Object>> canceled = new CompletableFuture<>();
        // Canceling discards the partial file and resets the received count, so record it first.
        AtomicLong receivedAtCancel = new AtomicLong(-1);
        StalledResourceHandler handler = new StalledResourceHandler(head, 2 * head.length);
        try {
            List<Object> state =
                    runDownload(target, handler, canceled, new CefDownloadHandlerAdapter() {
                        @Override
                        public void onDownloadUpdated(CefBrowser browser, CefDownloadItem item,
                                CefDownloadItemCallback callback) {
                            if (item.isCanceled()) {
                                canceled.complete(
                                        Arrays.asList(receivedAtCancel.get(), item.getTotalBytes(),
                                                item.isInProgress(), item.isComplete()));
                            } else if (item.isInProgress() && item.getReceivedBytes() > 0
                                    && receivedAtCancel.compareAndSet(
                                            -1, item.getReceivedBytes())) {
                                callback.cancel();
                            }
                        }
                    });
            assertEquals(Arrays.asList((long) head.length, 2L * head.length, false, false), state);
            assertEquals(1, handler.requests.get());
        } finally {
            handler.release();
            deleteRecursively(dir);
        }
    }

    // Chromium removes partial files asynchronously, so tolerate late changes.
    private static void deleteRecursively(Path dir) throws IOException {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }
}

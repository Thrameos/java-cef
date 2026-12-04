// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefSchemeHandlerFactory;
import org.cef.callback.CefSchemeRegistrar;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefResourceHandler;
import org.cef.network.CefRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test CefSchemeRegistrar and CefSchemeHandlerFactory.
@ExtendWith(TestSetupExtension.class)
class SchemeHandlerTest {
    // Standard schemes registered during CEF startup. Two are registered so
    // that the list passed to the renderer process has more than one entry.
    private static final String CUSTOM_SCHEME = "jcef-test";
    private static final String SECOND_CUSTOM_SCHEME = "jcef-test-second";
    private static final long TIMEOUT_SECONDS = 10;

    private static boolean registered_ = false;
    private static boolean customSchemeAdded_ = false;
    private static boolean secondCustomSchemeAdded_ = false;
    private static boolean duplicateSchemeAdded_ = true;

    // Called by TestSetupExtension during CEF startup.
    static synchronized void registerCustomSchemes(CefSchemeRegistrar registrar) {
        registered_ = true;
        customSchemeAdded_ = registrar.addCustomScheme(CUSTOM_SCHEME, true /* isStandard */,
                false /* isLocal */, false /* isDisplayIsolated */, true /* isSecure */,
                true /* isCorsEnabled */, false /* isCspBypassing */, false /* isFetchEnabled */);
        duplicateSchemeAdded_ = registrar.addCustomScheme(
                CUSTOM_SCHEME, true, false, false, true, true, false, false);
        secondCustomSchemeAdded_ = registrar.addCustomScheme(
                SECOND_CUSTOM_SCHEME, true, false, false, true, true, false, false);
    }

    @AfterEach
    void clearFactories() {
        assertTrue(CefApp.getInstance().clearSchemeHandlerFactories());
    }

    // A factory request.
    private static final class Created {
        boolean hasBrowser;
        boolean frameIsMain;
        String schemeName;
        String url;
    }

    // Serves a page that reports its location in the title, and records
    // create() calls.
    private static final class Factory implements CefSchemeHandlerFactory {
        private final List<Created> created_ = new ArrayList<>();

        @Override
        public synchronized CefResourceHandler create(
                CefBrowser browser, CefFrame frame, String schemeName, CefRequest request) {
            Created created = new Created();
            created.hasBrowser = browser != null;
            created.frameIsMain = frame != null && frame.isMain();
            created.schemeName = schemeName;
            created.url = request.getURL();
            created_.add(created);
            return new TestResourceHandler("<html><body><script>document.title='loaded:'"
                            + "+location.host+location.pathname;</script></body></html>",
                    "text/html", null);
        }

        synchronized List<Created> created() {
            return new ArrayList<>(created_);
        }

        // Returns the requests for the URL, ignoring others such as the favicon.
        synchronized List<Created> created(String url) {
            List<Created> result = new ArrayList<>();
            for (Created created : created_) {
                if (created.url.equals(url)) result.add(created);
            }
            return result;
        }
    }

    private static final class SchemeFrame extends TestFrame {
        final CompletableFuture<String> loaded = new CompletableFuture<>();
        final CompletableFuture<String> failed = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        SchemeFrame(String url) {
            client_.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override
                public void onTitleChange(CefBrowser browser, String title) {
                    if (title.startsWith("loaded:")) loaded.complete(title.substring(7));
                }
            });
            createBrowser(url, true /* useOSR */);
        }

        @Override
        public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode errorCode,
                String errorText, String failedUrl) {
            if (frame.isMain()) failed.complete(failedUrl);
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        void closeAndWait() throws Exception {
            SwingUtilities.invokeAndWait(this::terminateTest);
            closed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(this::dispose);
        }
    }

    private static SchemeFrame open(String url) throws Exception {
        AtomicReference<SchemeFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new SchemeFrame(url)));
        return frame.get();
    }

    // Loads the URL and returns the location reported by the page.
    private static String load(String url) throws Exception {
        SchemeFrame frame = open(url);
        try {
            return frame.loaded.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            frame.closeAndWait();
        }
    }

    // Loads the URL and returns the URL that failed to load.
    private static String loadFails(String url) throws Exception {
        SchemeFrame frame = open(url);
        try {
            return frame.failed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            frame.closeAndWait();
        }
    }

    @Test
    void customSchemeRegistration() {
        synchronized (SchemeHandlerTest.class) {
            assertTrue(registered_, "onRegisterCustomSchemes was not called");
            assertTrue(customSchemeAdded_);
            assertTrue(secondCustomSchemeAdded_);
            // A scheme may only be registered once.
            assertFalse(duplicateSchemeAdded_);
        }
    }

    @Test
    void httpsDomainFactory() throws Exception {
        Factory factory = new Factory();
        assertTrue(
                CefApp.getInstance().registerSchemeHandlerFactory("https", "scheme.test", factory));
        assertEquals("scheme.test/page.html", load("https://scheme.test/page.html"));

        List<Created> created = factory.created("https://scheme.test/page.html");
        assertEquals(1, created.size());
        assertTrue(created.get(0).hasBrowser);
        assertTrue(created.get(0).frameIsMain);
        assertEquals("https", created.get(0).schemeName);
        assertEquals("https://scheme.test/page.html", created.get(0).url);
    }

    @Test
    void httpsFactoryIgnoresOtherDomains() throws Exception {
        Factory factory = new Factory();
        assertTrue(
                CefApp.getInstance().registerSchemeHandlerFactory("https", "scheme.test", factory));
        String url = "https://other-scheme.test/page.html";
        assertEquals(url, loadFails(url));
        assertTrue(factory.created().isEmpty());
    }

    @Test
    void clearedFactoryIsNotUsed() throws Exception {
        Factory factory = new Factory();
        assertTrue(
                CefApp.getInstance().registerSchemeHandlerFactory("https", "scheme.test", factory));
        assertTrue(CefApp.getInstance().clearSchemeHandlerFactories());
        String url = "https://scheme.test/page.html";
        assertEquals(url, loadFails(url));
        assertTrue(factory.created().isEmpty());
    }

    @Test
    void factoryReturningNullFailsLoad() throws Exception {
        List<String> urls = new ArrayList<>();
        assertTrue(CefApp.getInstance().registerSchemeHandlerFactory(
                "https", "scheme.test", (browser, frame, schemeName, request) -> {
                    synchronized (urls) {
                        urls.add(request.getURL());
                    }
                    return null;
                }));
        String url = "https://scheme.test/page.html";
        assertEquals(url, loadFails(url));
        synchronized (urls) {
            assertEquals(url, urls.get(0));
        }
    }

    @Test
    void customStandardScheme() throws Exception {
        Factory factory = new Factory();
        // An empty domain matches all hosts.
        assertTrue(CefApp.getInstance().registerSchemeHandlerFactory(CUSTOM_SCHEME, "", factory));
        // Standard scheme URLs are canonicalized like https URLs, and the
        // renderer process sees the host.
        assertEquals(
                "scheme.test/page.html", load(CUSTOM_SCHEME + "://Scheme.Test/a/../page.html"));

        List<Created> created = factory.created(CUSTOM_SCHEME + "://scheme.test/page.html");
        assertEquals(1, created.size());
        assertEquals(CUSTOM_SCHEME, created.get(0).schemeName);
        assertEquals(CUSTOM_SCHEME + "://scheme.test/page.html", created.get(0).url);
        assertTrue(created.get(0).frameIsMain);
    }

    @Test
    void secondCustomStandardScheme() throws Exception {
        Factory factory = new Factory();
        assertTrue(CefApp.getInstance().registerSchemeHandlerFactory(
                SECOND_CUSTOM_SCHEME, "scheme.test", factory));
        // The renderer process only sees the host if it also registered the
        // second scheme as standard.
        assertEquals("scheme.test/page.html",
                load(SECOND_CUSTOM_SCHEME + "://Scheme.Test/a/../page.html"));

        List<Created> created = factory.created(SECOND_CUSTOM_SCHEME + "://scheme.test/page.html");
        assertEquals(1, created.size());
        assertEquals(SECOND_CUSTOM_SCHEME, created.get(0).schemeName);
    }
}

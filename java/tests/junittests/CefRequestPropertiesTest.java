// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.network.CefRequest;
import org.cef.network.CefRequest.ReferrerPolicy;
import org.cef.network.CefRequest.ResourceType;
import org.cef.network.CefRequest.TransitionType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

// Test CefRequest flags, referrers and the properties of requests made by a
// browser.
@ExtendWith(TestSetupExtension.class)
class CefRequestPropertiesTest {
    private static final String REFERRER = "https://referrer.test/path/page.html?q";
    private static final String REFERRER_ORIGIN = "https://referrer.test/";
    private static final long TIMEOUT_SECONDS = 10;
    // Loading the page and all of its subresources can be slow on CI.
    private static final long LOAD_TIMEOUT_SECONDS = 30;

    @Test
    void newRequestDefaults() {
        CefRequest request = CefRequest.create();
        assertEquals(0, request.getIdentifier());
        assertFalse(request.isReadOnly());
        assertEquals(0, request.getFlags());
        assertEquals("", request.getFirstPartyForCookies());
        assertEquals("", request.getReferrerURL());
        assertEquals(ReferrerPolicy.REFERRER_POLICY_DEFAULT, request.getReferrerPolicy());
        assertEquals(ResourceType.RT_SUB_RESOURCE, request.getResourceType());
        assertEquals(TransitionType.TT_EXPLICIT, request.getTransitionType());
        request.dispose();
    }

    @Test
    void flagsAndFirstPartyForCookies() {
        CefRequest request = CefRequest.create();
        int flags = CefRequest.CefUrlRequestFlags.UR_FLAG_SKIP_CACHE
                | CefRequest.CefUrlRequestFlags.UR_FLAG_NO_DOWNLOAD_DATA;
        request.setFlags(flags);
        assertEquals(flags, request.getFlags());
        request.setFirstPartyForCookies("https://cookies.test/");
        assertEquals("https://cookies.test/", request.getFirstPartyForCookies());
        request.dispose();
    }

    private static CefRequest requestWithReferrer(ReferrerPolicy policy) {
        CefRequest request = CefRequest.create();
        request.setURL("https://request.test/page.html");
        request.setReferrer(REFERRER, policy);
        return request;
    }

    // Returns the referrer URL that CEF keeps for the policy.
    private static String referrerFor(ReferrerPolicy policy) {
        CefRequest request = requestWithReferrer(policy);
        try {
            return request.getReferrerURL();
        } finally {
            request.dispose();
        }
    }

    @Test
    void referrerPolicies() {
        ReferrerPolicy[] policies = {ReferrerPolicy.REFERRER_POLICY_DEFAULT,
                ReferrerPolicy
                        .REFERRER_POLICY_REDUCE_REFERRER_GRANULARITY_ON_TRANSITION_CROSS_ORIGIN,
                ReferrerPolicy.REFERRER_POLICY_ORIGIN_ONLY_ON_TRANSITION_CROSS_ORIGIN,
                ReferrerPolicy.REFERRER_POLICY_NEVER_CLEAR_REFERRER,
                ReferrerPolicy.REFERRER_POLICY_ORIGIN,
                ReferrerPolicy.REFERRER_POLICY_CLEAR_REFERRER_ON_TRANSITION_CROSS_ORIGIN,
                ReferrerPolicy.REFERRER_POLICY_ORIGIN_CLEAR_ON_TRANSITION_FROM_SECURE_TO_INSECURE,
                ReferrerPolicy.REFERRER_POLICY_NO_REFERRER};
        for (ReferrerPolicy policy : policies) {
            CefRequest request = requestWithReferrer(policy);
            assertEquals(policy, request.getReferrerPolicy());
            request.dispose();
        }

        // The referrer is sanitized for the cross-origin request URL.
        assertEquals(REFERRER, referrerFor(ReferrerPolicy.REFERRER_POLICY_DEFAULT));
        assertEquals(REFERRER, referrerFor(ReferrerPolicy.REFERRER_POLICY_NEVER_CLEAR_REFERRER));
        assertEquals(REFERRER_ORIGIN, referrerFor(ReferrerPolicy.REFERRER_POLICY_ORIGIN));
        assertEquals(REFERRER_ORIGIN,
                referrerFor(ReferrerPolicy.REFERRER_POLICY_ORIGIN_ONLY_ON_TRANSITION_CROSS_ORIGIN));
        assertEquals(REFERRER_ORIGIN,
                referrerFor(
                        ReferrerPolicy
                                .REFERRER_POLICY_REDUCE_REFERRER_GRANULARITY_ON_TRANSITION_CROSS_ORIGIN));
        // The request is secure to secure, so the origin is kept.
        assertEquals(REFERRER_ORIGIN,
                referrerFor(
                        ReferrerPolicy
                                .REFERRER_POLICY_ORIGIN_CLEAR_ON_TRANSITION_FROM_SECURE_TO_INSECURE));
        assertEquals("",
                referrerFor(
                        ReferrerPolicy.REFERRER_POLICY_CLEAR_REFERRER_ON_TRANSITION_CROSS_ORIGIN));
        assertEquals("", referrerFor(ReferrerPolicy.REFERRER_POLICY_NO_REFERRER));
    }

    // The requests seen by onBeforeBrowse() and onBeforeResourceLoad().
    private static final class RequestInfo {
        long identifier;
        boolean readOnly;
        ResourceType resourceType;
        TransitionType transitionType;
    }

    private static final String PAGE_URL = "https://request.test/page.html";
    private static final String[][] SUBRESOURCES = {
            {"style.css", "@font-face{font-family:f;src:url(font.woff)}body{font-family:f}",
                    "text/css"},
            {"script.js", "", "text/javascript"},
            {"image.png", "", "image/png"},
            {"frame.html", "<html><body>frame</body></html>", "text/html"},
            {"font.woff", "", "font/woff"},
            {"data.txt", "data", "text/plain"},
            {"worker.js", "", "text/javascript"},
            {"ping.txt", "", "text/plain"},
    };

    private static final class RequestFrame extends TestFrame {
        final Map<String, RequestInfo> browses = new ConcurrentHashMap<>();
        final Map<String, RequestInfo> loads = new ConcurrentHashMap<>();
        final CompletableFuture<Void> allLoaded = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        RequestFrame() {
            addResource(PAGE_URL,
                    "<html><head><link rel='stylesheet' href='style.css'>"
                            + "<script src='script.js'></script></head><body>Text"
                            + "<img src='image.png'><iframe src='frame.html'></iframe>"
                            + "<script>fetch('data.txt');new Worker('worker.js');"
                            + "navigator.sendBeacon('ping.txt','x');</script></body></html>",
                    "text/html");
            for (String[] resource : SUBRESOURCES) {
                addResource("https://request.test/" + resource[0], resource[1], resource[2]);
            }
            createBrowser(PAGE_URL, true /* useOSR */);
        }

        private static RequestInfo info(CefRequest request) {
            RequestInfo info = new RequestInfo();
            info.identifier = request.getIdentifier();
            info.readOnly = request.isReadOnly();
            info.resourceType = request.getResourceType();
            info.transitionType = request.getTransitionType();
            return info;
        }

        @Override
        public boolean onBeforeBrowse(CefBrowser browser, CefFrame frame, CefRequest request,
                boolean userGesture, boolean isRedirect) {
            browses.put(request.getURL(), info(request));
            return false;
        }

        @Override
        public boolean onBeforeResourceLoad(
                CefBrowser browser, CefFrame frame, CefRequest request) {
            loads.put(request.getURL(), info(request));
            if (missingLoads().isEmpty()) allLoaded.complete(null);
            return false;
        }

        // Returns the expected URLs not yet seen by onBeforeResourceLoad().
        List<String> missingLoads() {
            List<String> missing = new ArrayList<>();
            if (!loads.containsKey(PAGE_URL)) missing.add(PAGE_URL);
            for (String[] resource : SUBRESOURCES) {
                String url = "https://request.test/" + resource[0];
                if (!loads.containsKey(url)) missing.add(url);
            }
            return missing;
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

    @Test
    void browserRequestProperties() throws Exception {
        // Each subresource uses a different resource type.
        AtomicReference<RequestFrame> frame = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> frame.set(new RequestFrame()));
        try {
            frame.get().allLoaded.get(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            fail("Requests not seen: " + frame.get().missingLoads());
        } finally {
            frame.get().closeAndWait();
        }
        RequestFrame test = frame.get();

        // Navigation requests are read-only in onBeforeBrowse().
        RequestInfo main = test.browses.get(PAGE_URL);
        assertTrue(main.readOnly);
        assertEquals(ResourceType.RT_MAIN_FRAME, main.resourceType);
        assertEquals(TransitionType.TT_EXPLICIT, main.transitionType);
        RequestInfo subframe = test.browses.get("https://request.test/frame.html");
        assertTrue(subframe.readOnly);
        assertEquals(ResourceType.RT_SUB_FRAME, subframe.resourceType);
        assertEquals(TransitionType.TT_AUTO_SUBFRAME, subframe.transitionType);

        // Requests are writable in onBeforeResourceLoad() and have identifiers.
        Map<String, ResourceType> expected = new HashMap<>();
        expected.put(PAGE_URL, ResourceType.RT_MAIN_FRAME);
        expected.put("https://request.test/style.css", ResourceType.RT_STYLESHEET);
        expected.put("https://request.test/script.js", ResourceType.RT_SCRIPT);
        expected.put("https://request.test/image.png", ResourceType.RT_IMAGE);
        expected.put("https://request.test/frame.html", ResourceType.RT_SUB_FRAME);
        expected.put("https://request.test/font.woff", ResourceType.RT_FONT_RESOURCE);
        expected.put("https://request.test/data.txt", ResourceType.RT_XHR);
        expected.put("https://request.test/worker.js", ResourceType.RT_WORKER);
        expected.put("https://request.test/ping.txt", ResourceType.RT_PING);
        Set<Long> identifiers = new HashSet<>();
        for (Map.Entry<String, ResourceType> entry : expected.entrySet()) {
            RequestInfo info = test.loads.get(entry.getKey());
            assertEquals(entry.getValue(), info.resourceType, entry.getKey());
            assertFalse(info.readOnly, entry.getKey());
            assertTrue(info.identifier != 0, entry.getKey());
            assertTrue(identifiers.add(info.identifier), entry.getKey());
        }
        assertEquals(TransitionType.TT_EXPLICIT, test.loads.get(PAGE_URL).transitionType);
        assertEquals(TransitionType.TT_AUTO_SUBFRAME,
                test.loads.get("https://request.test/frame.html").transitionType);
    }
}

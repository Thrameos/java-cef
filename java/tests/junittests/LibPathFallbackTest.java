// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.CefApp;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Method;

// G155: CefApp.getJcefLibPath() walks java.library.path looking for the folder
// that holds libjcef. When the library was loaded from a folder that is NOT on
// java.library.path (e.g. via a custom SystemBootstrap), the scan finds nothing
// and the method returns the raw, un-split java.library.path string. That whole
// multi-entry list is then used as if it were a single directory (helper path,
// macOS framework path), so startup silently uses a nonsensical folder.
//
// The method is pure Java and reads java.library.path live, so this is tested in
// isolation without touching CEF or the shared natives.
class LibPathFallbackTest {
    private static String callGetJcefLibPath() throws Exception {
        Method m = CefApp.class.getDeclaredMethod("getJcefLibPath");
        m.setAccessible(true);
        return (String) m.invoke(null);
    }

    @Test
    void multiEntryPathWithNoLibraryIsNotReturnedWhole() throws Exception {
        String saved = System.getProperty("java.library.path");
        try {
            String fake = "/jcef-nonexistent-A" + File.pathSeparator + "/jcef-nonexistent-B";
            System.setProperty("java.library.path", fake);

            String result = callGetJcefLibPath();

            // BUG: result == fake, i.e. the entire path list returned as one folder.
            assertFalse(result != null && result.contains(File.pathSeparator),
                    "getJcefLibPath returned the entire java.library.path list as a single "
                            + "folder instead of signalling that the library was not found: "
                            + result);
        } finally {
            System.setProperty("java.library.path", saved);
        }
    }

    // Control: when java.library.path really does contain the folder with
    // libjcef.so (the configuration every normal run uses), the method returns
    // that single existing directory.
    @Test
    void singleRealEntryIsResolved() throws Exception {
        String result = callGetJcefLibPath();
        assertFalse(result == null, "expected a resolved lib path in the test configuration");
        assertFalse(result.contains(File.pathSeparator),
                "control: resolved path should be a single directory: " + result);
        assertTrue(new File(result).isDirectory(), "control: not a directory: " + result);
    }
}

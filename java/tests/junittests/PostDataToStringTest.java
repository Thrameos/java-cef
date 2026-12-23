// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.network.CefPostDataElement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.concurrent.TimeUnit;

// The time for CefPostDataElement.toString() must grow with the size of the
// data, not with its square.
@ExtendWith(TestSetupExtension.class)
class PostDataToStringTest {
    // Returns the shortest time of a few runs, to leave out other load.
    private static long measure(int size, String mimeType) {
        CefPostDataElement element = CefPostDataElement.create();
        element.setToBytes(size, new byte[size]);
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 3; ++i) {
            long start = System.nanoTime();
            int length = element.toString(mimeType).length();
            best = Math.min(best, System.nanoTime() - start);
            assertTrue(length > size);
        }
        element.dispose();
        return TimeUnit.NANOSECONDS.toMillis(best);
    }

    private static void checkGrowth(String mimeType) {
        measure(10000, mimeType); // Warm up.
        long small = measure(50000, mimeType);
        long large = measure(100000, mimeType);
        String times = "50000 bytes: " + small + " ms, 100000 bytes: " + large + " ms";
        System.out.println(times);
        // Twice the size takes about twice the time if it is linear and four
        // times if it is quadratic. Short times are too noisy to compare.
        assertTrue(large < 500 || large < 3 * small, times);
    }

    // Control: text is converted at once.
    @Test
    void textIsLinear() {
        checkGrowth("text/plain");
    }

    @Test
    void binaryIsLinear() {
        checkGrowth(null);
    }
}

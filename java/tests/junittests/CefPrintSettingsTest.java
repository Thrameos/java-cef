// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.misc.CefPageRange;
import org.cef.misc.CefPrintSettings;
import org.cef.misc.CefPrintSettings.ColorModel;
import org.cef.misc.CefPrintSettings.DuplexMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Vector;

// Exercise the setters and getters of standalone print settings.
@ExtendWith(TestSetupExtension.class)
class CefPrintSettingsTest {
    @Test
    void newSettingsAreValidAndWritable() {
        CefPrintSettings settings = CefPrintSettings.create();
        assertTrue(settings.isValid());
        assertFalse(settings.isReadOnly());
        assertEquals(0, settings.getPageRangesCount());
        settings.dispose();
        assertFalse(settings.isValid());
    }

    @Test
    void scalarValuesRoundTrip() {
        CefPrintSettings settings = CefPrintSettings.create();

        settings.setOrientation(true);
        assertTrue(settings.isLandscape());
        settings.setOrientation(false);
        assertFalse(settings.isLandscape());

        settings.setDeviceName("Test Printer");
        assertEquals("Test Printer", settings.getDeviceName());

        settings.setDPI(300);
        assertEquals(300, settings.getDPI());

        settings.setSelectionOnly(true);
        assertTrue(settings.isSelectionOnly());
        settings.setSelectionOnly(false);
        assertFalse(settings.isSelectionOnly());

        settings.setCollate(true);
        assertTrue(settings.willCollate());
        settings.setCollate(false);
        assertFalse(settings.willCollate());

        settings.setCopies(3);
        assertEquals(3, settings.getCopies());

        settings.dispose();
    }

    @Test
    void pageRangesRoundTrip() {
        CefPrintSettings settings = CefPrintSettings.create();
        Vector<CefPageRange> ranges = new Vector<>();
        ranges.add(new CefPageRange(1, 3));
        ranges.add(new CefPageRange(5, 7));
        settings.setPageRanges(ranges);
        assertEquals(2, settings.getPageRangesCount());

        // Like JCEF's other getters that fill a Vector, getPageRanges() appends
        // to the existing contents.
        Vector<CefPageRange> readBack = new Vector<>();
        readBack.add(new CefPageRange(9, 9));
        settings.getPageRanges(readBack);
        assertEquals(3, readBack.size());
        assertEquals(9, readBack.get(0).from);
        assertEquals(1, readBack.get(1).from);
        assertEquals(3, readBack.get(1).to);
        assertEquals(5, readBack.get(2).from);
        assertEquals(7, readBack.get(2).to);

        settings.setPageRanges(new Vector<>());
        assertEquals(0, settings.getPageRangesCount());
        settings.dispose();
    }

    @Test
    void everyColorModelRoundTrips() {
        CefPrintSettings settings = CefPrintSettings.create();
        for (ColorModel model : ColorModel.values()) {
            settings.setColorModel(model);
            assertEquals(model, settings.getColorModel());
        }
        settings.dispose();
    }

    @Test
    void everyDuplexModeRoundTrips() {
        CefPrintSettings settings = CefPrintSettings.create();
        for (DuplexMode mode : DuplexMode.values()) {
            settings.setDuplexMode(mode);
            assertEquals(mode, settings.getDuplexMode());
        }
        settings.dispose();
    }
}

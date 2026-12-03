// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.misc.CefPdfPrintSettings;
import org.cef.misc.CefPdfPrintSettings.MarginType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Exercise CefPdfPrintSettings and their use by CefBrowser.printToPDF().
//
// The PDF checks read page dictionaries as text. Chromium writes them
// uncompressed, with each page's size in its /MediaBox entry.
@ExtendWith(TestSetupExtension.class)
class CefPdfPrintSettingsTest {
    private static final String TEST_URL = "https://pdf.test/page.html";
    // Two pages: the second heading starts a new page.
    private static final String CONTENT = "<html><body><h1>Page 1</h1>"
            + "<h1 style=\"break-before: page\">Page 2</h1></body></html>";
    private static final Pattern MEDIA_BOX =
            Pattern.compile("/MediaBox\\s*\\[\\s*0\\s+0\\s+([0-9.]+)\\s+([0-9.]+)\\s*\\]");
    private static final Pattern PAGE = Pattern.compile("/Type\\s*/Page\\b(?!s)");

    @TempDir
    Path tempDir;

    @Test
    void cloneCopiesEveryField() {
        CefPdfPrintSettings settings = new CefPdfPrintSettings();
        settings.landscape = true;
        settings.print_background = true;
        settings.scale = 0.5;
        settings.paper_width = 8.5;
        settings.paper_height = 11.0;
        settings.prefer_css_page_size = true;
        settings.margin_type = MarginType.CUSTOM;
        settings.margin_top = 1.0;
        settings.margin_right = 2.0;
        settings.margin_bottom = 3.0;
        settings.margin_left = 4.0;
        settings.page_ranges = "1-5, 8";
        settings.display_header_footer = true;
        settings.header_template = "<span class=title></span>";
        settings.footer_template = "<span class=pageNumber></span>";
        settings.generate_tagged_pdf = true;
        settings.generate_document_outline = true;

        CefPdfPrintSettings copy = settings.clone();
        assertNotSame(settings, copy);
        assertTrue(copy.landscape);
        assertTrue(copy.print_background);
        assertEquals(0.5, copy.scale);
        assertEquals(8.5, copy.paper_width);
        assertEquals(11.0, copy.paper_height);
        assertTrue(copy.prefer_css_page_size);
        assertEquals(MarginType.CUSTOM, copy.margin_type);
        assertEquals(1.0, copy.margin_top);
        assertEquals(2.0, copy.margin_right);
        assertEquals(3.0, copy.margin_bottom);
        assertEquals(4.0, copy.margin_left);
        assertEquals("1-5, 8", copy.page_ranges);
        assertTrue(copy.display_header_footer);
        assertEquals("<span class=title></span>", copy.header_template);
        assertEquals("<span class=pageNumber></span>", copy.footer_template);
        assertTrue(copy.generate_tagged_pdf);
        assertTrue(copy.generate_document_outline);

        copy.scale = 1.0;
        assertEquals(0.5, settings.scale);
    }

    @Test
    void landscapeSettingRotatesPage() throws IOException {
        CefPdfPrintSettings portrait = new CefPdfPrintSettings();
        CefPdfPrintSettings landscape = new CefPdfPrintSettings();
        landscape.landscape = true;
        List<Result> results = printAll(portrait, landscape);

        double[] size = pageSize(checkWritten(results.get(0)));
        assertTrue(size[0] < size[1], "portrait page is " + size[0] + "x" + size[1]);
        size = pageSize(checkWritten(results.get(1)));
        assertTrue(size[0] > size[1], "landscape page is " + size[0] + "x" + size[1]);
    }

    @Test
    void paperSizeIsApplied() throws IOException {
        // Paper dimensions are in inches; PDF page dimensions are in points.
        CefPdfPrintSettings settings = new CefPdfPrintSettings();
        settings.paper_width = 4.0;
        settings.paper_height = 6.0;
        double[] size = pageSize(checkWritten(printAll(settings).get(0)));
        assertEquals(288.0, size[0], 1.0);
        assertEquals(432.0, size[1], 1.0);
    }

    @Test
    void pageRangesSelectPages() throws IOException {
        CefPdfPrintSettings all = new CefPdfPrintSettings();
        CefPdfPrintSettings second = new CefPdfPrintSettings();
        second.page_ranges = "2";
        CefPdfPrintSettings missing = new CefPdfPrintSettings();
        missing.page_ranges = "5";
        List<Result> results = printAll(all, second, missing);

        assertEquals(2, pageCount(checkWritten(results.get(0))));
        assertEquals(1, pageCount(checkWritten(results.get(1))));

        // The document has no page 5.
        Result failed = results.get(2);
        assertFalse(failed.ok);
        assertEquals("", failed.path);
        assertFalse(Files.exists(failed.requested));
    }

    private static class Result {
        final Path requested;
        final String path;
        final boolean ok;

        Result(Path requested, String path, boolean ok) {
            this.requested = requested;
            this.path = path;
            this.ok = ok;
        }
    }

    // Loads the test page once and prints it with each of |settings| in turn.
    private List<Result> printAll(CefPdfPrintSettings... settings) {
        List<Result> results = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        TestFrame frame = new TestFrame() {
            @Override
            protected void setupTest() {
                addResource(TEST_URL, CONTENT, "text/html");
                createBrowser(TEST_URL);
                super.setupTest();
            }

            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                if (frame.isMain()) printNext(browser);
            }

            private void printNext(CefBrowser browser) {
                int index = results.size();
                if (index == settings.length) {
                    done.countDown();
                    return;
                }
                Path path = tempDir.resolve("print" + index + ".pdf");
                browser.printToPDF(path.toString(), settings[index], (resultPath, ok) -> {
                    results.add(new Result(path, resultPath, ok));
                    printNext(browser);
                });
            }
        };
        boolean finished = false;
        try {
            finished = done.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        frame.terminateTest();
        frame.awaitCompletion();
        assertTrue(finished, "printed " + results.size() + " of " + settings.length);
        return results;
    }

    private static Path checkWritten(Result result) {
        assertTrue(result.ok, "printToPDF failed for " + result.requested);
        assertEquals(result.requested.toString(), result.path);
        return result.requested;
    }

    private static String readPdf(Path pdf) throws IOException {
        String text = new String(Files.readAllBytes(pdf), StandardCharsets.ISO_8859_1);
        assertTrue(text.startsWith("%PDF-"), "not a PDF file");
        return text;
    }

    // Returns the {width, height} in points of the first page.
    private static double[] pageSize(Path pdf) throws IOException {
        Matcher matcher = MEDIA_BOX.matcher(readPdf(pdf));
        assertTrue(matcher.find(), "no /MediaBox in PDF");
        return new double[] {
                Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2))};
    }

    private static int pageCount(Path pdf) throws IOException {
        Matcher matcher = PAGE.matcher(readPdf(pdf));
        int count = 0;
        while (matcher.find()) count++;
        return count;
    }
}

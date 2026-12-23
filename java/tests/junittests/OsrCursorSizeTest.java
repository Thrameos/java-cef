// Copyright (c) 2026 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package tests.junittests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.cef.browser.CefBrowser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Robot;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

// Test the size of a page's custom cursor in an off-screen browser. The cursor that Windows shows
// is read back with PowerShell. These tests move the mouse.
@EnabledOnOs(OS.WINDOWS)
@ExtendWith(TestSetupExtension.class)
class OsrCursorSizeTest {
    private static final String URL = "https://jcef.test/cursor.html";

    // Prints the size of the red area of the cursor that is shown.
    private static final String SCRIPT = String.join("\n", "$ErrorActionPreference = 'Stop'",
            "$ProgressPreference = 'SilentlyContinue'",
            "Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @'",
            "using System; using System.Drawing; using System.Runtime.InteropServices;",
            "public static class Shown {", "  [StructLayout(LayoutKind.Sequential)] struct Info {",
            "    public int size; public int flags; public IntPtr cursor; public int x; public int y; }",
            "  [DllImport(\"user32.dll\")] static extern bool GetCursorInfo(ref Info info);",
            "  [DllImport(\"user32.dll\")] static extern bool DrawIconEx(IntPtr dc, int x, int y,",
            "      IntPtr icon, int width, int height, int step, IntPtr brush, int flags);",
            "  public static string RedSize() {",
            "    Info info = new Info(); info.size = Marshal.SizeOf(typeof(Info));",
            "    if (!GetCursorInfo(ref info)) return \"no cursor\";",
            "    using (Bitmap bitmap = new Bitmap(128, 128)) {",
            "      using (Graphics g = Graphics.FromImage(bitmap)) {",
            "        g.Clear(Color.White); IntPtr dc = g.GetHdc();",
            "        DrawIconEx(dc, 0, 0, info.cursor, 0, 0, 0, IntPtr.Zero, 3); g.ReleaseHdc(dc); }",
            "      int left = 128, top = 128, right = -1, bottom = -1;",
            "      for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {",
            "        Color c = bitmap.GetPixel(x, y);",
            "        if (c.R > 200 && c.G < 80 && c.B < 80) {",
            "          left = Math.Min(left, x); right = Math.Max(right, x);",
            "          top = Math.Min(top, y); bottom = Math.Max(bottom, y); } }",
            "      return right < 0 ? \"no red\" : (right - left + 1) + \"x\" + (bottom - top + 1);",
            "    } } }", "'@", "[Shown]::RedSize()");

    private static final class Frame extends TestFrame implements AutoCloseable {
        final CompletableFuture<Void> loaded = new CompletableFuture<>();
        final CompletableFuture<Void> closed = new CompletableFuture<>();

        void open(String page) {
            addResource(URL, page, "text/html");
            createBrowser(URL, true);
            setLocation(150, 100);
            setAlwaysOnTop(true);
            toFront();
        }

        @Override
        public void onLoadingStateChange(
                CefBrowser browser, boolean isLoading, boolean canGoBack, boolean canGoForward) {
            if (!isLoading && loaded != null) loaded.complete(null);
        }

        Point center() {
            Component component = browser_.getUIComponent();
            Point point = component.getLocationOnScreen();
            point.translate(component.getWidth() / 2, component.getHeight() / 2);
            return point;
        }

        @Override
        protected void cleanupTest() {
            super.cleanupTest();
            closed.complete(null);
        }

        @Override
        public void close() throws Exception {
            try {
                SwingUtilities.invokeAndWait(this::terminateTest);
                closed.get(10, TimeUnit.SECONDS);
            } finally {
                SwingUtilities.invokeAndWait(this::dispose);
            }
        }
    }

    private static String redCursor(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    private static String shownCursorSize() throws Exception {
        String encoded =
                Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_16LE));
        Process process = new ProcessBuilder(
                "powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
                                  .redirectError(ProcessBuilder.Redirect.INHERIT)
                                  .start();
        process.getOutputStream().close();
        String last = "";
        try (BufferedReader reader = new BufferedReader(
                     new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.trim().isEmpty()) last = line.trim();
            }
        }
        process.waitFor(30, TimeUnit.SECONDS);
        return last;
    }

    private static String showCursor(int width, int height) throws Exception {
        String page = "<html><body style=\"width:100vw;height:100vh;margin:0;cursor:url("
                + "data:image/png;base64," + redCursor(width, height) + "),auto\"></body></html>";
        AtomicReference<Frame> created = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Frame frame = new Frame();
            frame.open(page);
            created.set(frame);
        });
        try (Frame frame = created.get()) {
            frame.loaded.get(10, TimeUnit.SECONDS);
            Thread.sleep(1000);
            AtomicReference<Point> center = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> center.set(frame.center()));
            Robot robot = new Robot();
            for (int i = 0; i < 10; i++) {
                robot.mouseMove(center.get().x + i, center.get().y);
                Thread.sleep(100);
            }
            return shownCursorSize();
        }
    }

    // Control: the size that Windows uses for cursors.
    @Test
    void systemSizedCursorKeepsItsSize() throws Exception {
        assertEquals("32x32", showCursor(32, 32));
    }

    @Test
    void smallNonSquareCursorKeepsItsSize() throws Exception {
        assertEquals("16x8", showCursor(16, 8));
    }
}

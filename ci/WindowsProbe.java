import org.cef.CefApp;
import org.cef.CefApp.CefAppState;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefAppHandlerAdapter;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.cef.handler.CefLoadHandlerAdapter;

import java.awt.BorderLayout;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

// quick: start and stop CEF at once. window: load a page in a window, close it, end.
public class WindowsProbe {
    public static void main(String[] args) throws Exception {
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(90000);
            } catch (InterruptedException e) {
                return;
            }
            System.out.println("PROBE HANG state=" + CefApp.getState());
            for (ThreadInfo t : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true))
                System.out.print(t);
            System.out.flush();
            Runtime.getRuntime().halt(3);
        });
        watchdog.setDaemon(true);
        watchdog.start();
        CountDownLatch terminated = new CountDownLatch(1);
        CefApp.startup(args);
        CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
            @Override
            public void stateHasChanged(CefAppState state) {
                if (state == CefAppState.TERMINATED) terminated.countDown();
            }
        });
        CefSettings settings = new CefSettings();
        settings.windowless_rendering_enabled = false;
        settings.root_cache_path = Files.createTempDirectory("probe").toString();
        CefApp app = CefApp.getInstance(settings);
        CefClient client = app.createClient();
        if (args[0].equals("window")) {
            CountDownLatch loaded = new CountDownLatch(1);
            CountDownLatch closed = new CountDownLatch(1);
            client.addLoadHandler(new CefLoadHandlerAdapter() {
                @Override
                public void onLoadEnd(CefBrowser browser, CefFrame frame, int status) {
                    loaded.countDown();
                }
            });
            client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
                @Override
                public void onBeforeClose(CefBrowser browser) {
                    closed.countDown();
                }
            });
            JFrame[] frame = new JFrame[1];
            CefBrowser[] browser = new CefBrowser[1];
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame("probe");
                frame[0].setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
                browser[0] = client.createBrowser("data:text/html,<h1>probe</h1>", false, false);
                frame[0].add(browser[0].getUIComponent(), BorderLayout.CENTER);
                frame[0].setSize(600, 400);
                frame[0].setVisible(true);
            });
            loaded.await();
            SwingUtilities.invokeAndWait(() -> {
                browser[0].setCloseAllowed();
                browser[0].close(true);
                frame[0].dispose();
            });
            closed.await();
        }
        app.dispose();
        terminated.await();
        System.out.println("PROBE OK " + args[0]);
        // Java has to end by itself from here.
    }
}

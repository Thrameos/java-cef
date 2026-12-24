import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;

// Runs the JUnit console and prints all stacks after 60 and 120 seconds.
public class StackLauncher {
    public static void main(String[] args) throws Exception {
        Thread t = new Thread(() -> {
            for (int i = 1; i <= 2; i++) {
                try {
                    Thread.sleep(60000);
                } catch (InterruptedException e) {
                    return;
                }
                System.out.println("STACKS " + i);
                for (ThreadInfo info : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true)) {
                    System.out.println("\"" + info.getThreadName() + "\" " + info.getThreadState() + " " + info.getLockName());
                    for (StackTraceElement e : info.getStackTrace()) System.out.println("    at " + e);
                }
                System.out.flush();
            }
        }, "stacks");
        t.setDaemon(true);
        t.start();
        org.junit.platform.console.ConsoleLauncher.main(args);
    }
}

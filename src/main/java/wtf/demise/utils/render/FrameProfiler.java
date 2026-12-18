package wtf.demise.utils.render;

import wtf.demise.utils.misc.ChatUtils;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class FrameProfiler {
    private static volatile boolean active = false;
    private static long windowStartNano = 0L;
    private static int framesInWindow = 0;

    private static final Map<String, Long> stageTotalsNano = new ConcurrentHashMap<>();
    private static final Map<String, Long> listenerTotalsNano = new ConcurrentHashMap<>();

    private static final File LOG_FILE = new File("demise_profiler.log");

    private FrameProfiler() {
    }

    public static boolean isActive() {
        return active;
    }

    public static void setActive(boolean enabled) {
        active = enabled;
        resetWindow();
        if (enabled) {
            writeLine("=== profiler started: " + LOG_FILE.getAbsolutePath() + " ===", true);
        }
    }

    public static long begin() {
        return active ? System.nanoTime() : 0L;
    }

    public static void endStage(String stage, long startNano) {
        if (!active || startNano == 0L) {
            return;
        }
        long elapsed = System.nanoTime() - startNano;
        stageTotalsNano.merge(stage, elapsed, Long::sum);
    }

    public static void recordListener(String listenerName, long elapsedNano) {
        if (!active || elapsedNano <= 0L) {
            return;
        }
        listenerTotalsNano.merge(listenerName, elapsedNano, Long::sum);
    }

    // flushes a 1-second summary of render stages and top listeners to chat + stdout
    public static void onFrameEnd() {
        if (!active) {
            return;
        }
        long now = System.nanoTime();
        if (windowStartNano == 0L) {
            windowStartNano = now;
        }
        framesInWindow++;

        long windowElapsed = now - windowStartNano;
        if (windowElapsed < 1_000_000_000L || framesInWindow == 0) {
            return;
        }

        double avgFrameMs = (windowElapsed / 1_000_000.0) / framesInWindow;
        int avgFps = (int) Math.round(framesInWindow * (1_000_000_000.0 / windowElapsed));

        StringBuilder stages = new StringBuilder();
        List<Map.Entry<String, Long>> stageList = new ArrayList<>(stageTotalsNano.entrySet());
        stageList.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        for (Map.Entry<String, Long> entry : stageList) {
            double ms = (entry.getValue() / 1_000_000.0) / framesInWindow;
            if (stages.length() > 0) {
                stages.append(" | ");
            }
            stages.append(String.format("%s: %.2fms", entry.getKey(), ms));
        }

        StringBuilder listeners = new StringBuilder();
        List<Map.Entry<String, Long>> listenerList = new ArrayList<>(listenerTotalsNano.entrySet());
        listenerList.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        int limit = Math.min(4, listenerList.size());
        for (int i = 0; i < limit; i++) {
            Map.Entry<String, Long> entry = listenerList.get(i);
            double ms = (entry.getValue() / 1_000_000.0) / framesInWindow;
            if (listeners.length() > 0) {
                listeners.append(", ");
            }
            listeners.append(String.format("%s=%.2fms", entry.getKey(), ms));
        }

        String summary = String.format("[Profiler] %dfps (%.2fms/f) | %s", avgFps, avgFrameMs, stages);
        ChatUtils.sendMessageClient(summary);
        System.out.println(summary);
        writeLine(summary, false);
        if (listeners.length() > 0) {
            String topMsg = "[Profiler Top Listeners] " + listeners;
            ChatUtils.sendMessageClient(topMsg);
            System.out.println(topMsg);
            writeLine(topMsg, false);
        }

        resetWindow();
    }

    // writes and immediately flushes each profiler sample to disk so external readers can tail it live
    private static void writeLine(String line, boolean overwrite) {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(LOG_FILE, !overwrite))) {
            writer.write(line);
            writer.newLine();
            writer.flush();
        } catch (IOException ex) {
            System.err.println("[FrameProfiler] failed writing log to " + LOG_FILE.getAbsolutePath() + ": " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    private static void resetWindow() {
        windowStartNano = System.nanoTime();
        framesInWindow = 0;
        stageTotalsNano.clear();
        listenerTotalsNano.clear();
    }
}

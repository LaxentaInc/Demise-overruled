package wtf.demise.utils.render;

import wtf.demise.utils.misc.ChatUtils;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class FrameProfiler {
    private static volatile boolean active = false;
    private static long windowStartNano = 0L;
    private static long prevFrameNano = 0L;
    private static long maxFrameNano = 0L;
    private static int spikeFrames = 0;
    private static int framesInWindow = 0;

    private static long lastGcCount = 0L;
    private static long lastGcTimeMs = 0L;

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
            lastGcCount = totalGcCount();
            lastGcTimeMs = totalGcTimeMs();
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

    // flushes a 1-second breakdown of fps, worst spike, gc pauses, render stages, and top listeners
    public static void onFrameEnd() {
        if (!active) {
            return;
        }
        long now = System.nanoTime();
        if (windowStartNano == 0L) {
            windowStartNano = now;
        }
        if (prevFrameNano != 0L) {
            long frameDt = now - prevFrameNano;
            if (frameDt > maxFrameNano) {
                maxFrameNano = frameDt;
            }
            if (frameDt > 16_700_000L) {
                spikeFrames++;
            }
        }
        prevFrameNano = now;
        framesInWindow++;

        long windowElapsed = now - windowStartNano;
        if (windowElapsed < 1_000_000_000L || framesInWindow == 0) {
            return;
        }

        double avgFrameMs = (windowElapsed / 1_000_000.0) / framesInWindow;
        double maxFrameMs = maxFrameNano / 1_000_000.0;
        int avgFps = (int) Math.round(framesInWindow * (1_000_000_000.0 / windowElapsed));

        long curGcCount = totalGcCount();
        long curGcTimeMs = totalGcTimeMs();
        long gcDeltaCount = Math.max(0L, curGcCount - lastGcCount);
        long gcDeltaMs = Math.max(0L, curGcTimeMs - lastGcTimeMs);
        lastGcCount = curGcCount;
        lastGcTimeMs = curGcTimeMs;

        Runtime rt = Runtime.getRuntime();
        long heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long heapMaxMb = rt.maxMemory() / (1024L * 1024L);

        long knownTopNano = stageTotalsNano.getOrDefault("world", 0L)
                + stageTotalsNano.getOrDefault("gui_overlay", 0L)
                + stageTotalsNano.getOrDefault("tick", 0L)
                + stageTotalsNano.getOrDefault("fbo_blit", 0L)
                + stageTotalsNano.getOrDefault("swap", 0L);
        double otherMs = Math.max(0.0, (windowElapsed - knownTopNano) / 1_000_000.0) / framesInWindow;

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
        int limit = Math.min(6, listenerList.size());
        for (int i = 0; i < limit; i++) {
            Map.Entry<String, Long> entry = listenerList.get(i);
            double ms = (entry.getValue() / 1_000_000.0) / framesInWindow;
            if (listeners.length() > 0) {
                listeners.append(", ");
            }
            listeners.append(String.format("%s=%.2fms", entry.getKey(), ms));
        }

        String summary = String.format(
                "[Profiler] %dfps (avg %.2fms, max %.1fms, spikes=%d, other=%.2fms) | GC=%dx(%dms) Heap=%d/%dMB | %s",
                avgFps, avgFrameMs, maxFrameMs, spikeFrames, otherMs, gcDeltaCount, gcDeltaMs, heapUsedMb, heapMaxMb, stages
        );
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

    private static long totalGcCount() {
        long count = 0L;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            long c = bean.getCollectionCount();
            if (c > 0L) {
                count += c;
            }
        }
        return count;
    }

    private static long totalGcTimeMs() {
        long time = 0L;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            long t = bean.getCollectionTime();
            if (t > 0L) {
                time += t;
            }
        }
        return time;
    }

    private static void writeLine(String line, boolean overwrite) {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(LOG_FILE, !overwrite))) {
            writer.write(line);
            writer.newLine();
        } catch (IOException ex) {
            System.err.println("[FrameProfiler] failed writing log to " + LOG_FILE.getAbsolutePath() + ": " + ex.getMessage());
        }
    }

    private static void resetWindow() {
        windowStartNano = System.nanoTime();
        maxFrameNano = 0L;
        spikeFrames = 0;
        framesInWindow = 0;
        stageTotalsNano.clear();
        listenerTotalsNano.clear();
    }
}

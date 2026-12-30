package wtf.demise.features.modules.impl.misc.speaker;

import wtf.demise.Demise;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

// plays pre-rendered pa speaker wav clips sequentially on a dedicated daemon thread
public class SpeakerAudioPlayer {
    private static final String RESOURCE_ROOT = "/assets/minecraft/demise/sounds/speaker/";

    private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();
    private volatile float volumePercent = 80.0f;
    private volatile Clip activeClip;
    private Thread worker;

    public void setVolumePercent(float volumePercent) {
        this.volumePercent = Math.max(0.0f, Math.min(100.0f, volumePercent));
    }

    public synchronized void start() {
        if (worker != null && worker.isAlive()) {
            return;
        }
        worker = new Thread(this::runLoop, "Demise-Speaker-Audio");
        worker.setDaemon(true);
        worker.start();
    }

    public boolean isBusy() {
        return activeClip != null || !queue.isEmpty();
    }

    public void enqueue(String relativePath, boolean interruptCurrent) {
        start();
        if (interruptCurrent) {
            queue.clear();
            stopActiveClip();
        } else if (queue.size() >= 3) {
            // drop stale announcements if queue backs up during rapid combat
            return;
        }
        queue.offer(relativePath);
    }

    public void clear() {
        queue.clear();
        stopActiveClip();
    }

    private void stopActiveClip() {
        Clip clip = activeClip;
        if (clip != null) {
            clip.stop();
            clip.close();
        }
    }

    private void runLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                String path = queue.take();
                playBlocking(path);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void playBlocking(String relativePath) {
        String resourcePath = RESOURCE_ROOT + relativePath;
        InputStream raw = SpeakerAudioPlayer.class.getResourceAsStream(resourcePath);
        if (raw == null) {
            Demise.LOGGER.warn("speaker audio clip not found: {}", resourcePath);
            return;
        }

        try (BufferedInputStream buffered = new BufferedInputStream(raw);
             AudioInputStream audioIn = AudioSystem.getAudioInputStream(buffered)) {
            Clip clip = AudioSystem.getClip();
            activeClip = clip;
            final Object lock = new Object();
            final boolean[] finished = new boolean[]{false};

            clip.addLineListener(event -> {
                if (event.getType() == LineEvent.Type.STOP || event.getType() == LineEvent.Type.CLOSE) {
                    synchronized (lock) {
                        finished[0] = true;
                        lock.notifyAll();
                    }
                }
            });

            clip.open(audioIn);
            applyGain(clip);
            clip.start();

            synchronized (lock) {
                while (!finished[0]) {
                    lock.wait(250L);
                    if (!clip.isOpen()) {
                        break;
                    }
                }
            }
            clip.close();
        } catch (UnsupportedAudioFileException | IOException | LineUnavailableException ex) {
            Demise.LOGGER.error("failed to play speaker clip {}", resourcePath, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            activeClip = null;
        }
    }

    private void applyGain(Clip clip) {
        if (!clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
            return;
        }
        FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
        float linear = Math.max(0.0001f, volumePercent / 100.0f);
        float db = (float) (20.0 * Math.log10(linear));
        db = Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db));
        gain.setValue(db);
    }
}

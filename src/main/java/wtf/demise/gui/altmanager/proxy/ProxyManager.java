package wtf.demise.gui.altmanager.proxy;

import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import wtf.demise.Demise;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

// manages socks5 proxy entries, persistence in mainDir, and startup rotation for NetworkManager
public final class ProxyManager {
    public static final ProxyManager INSTANCE = new ProxyManager();
    private static final Logger LOGGER = LogManager.getLogger();

    private final List<ProxyEntry> proxies = new ArrayList<>();
    @Getter
    @Setter
    private boolean enabled = false;
    @Getter
    @Setter
    private boolean rotateOnLaunch = true;
    @Getter
    private int activeIndex = -1;
    private boolean initialized = false;

    private ProxyManager() {
    }

    // loads saved proxies and settings once per launch, rotating to a fresh proxy if rotateOnLaunch is enabled
    public synchronized void ensureLoaded() {
        if (initialized) {
            return;
        }
        initialized = true;
        load();
        if (enabled && rotateOnLaunch && !proxies.isEmpty()) {
            rotateRandom();
        }
    }

    public synchronized List<ProxyEntry> getProxies() {
        return Collections.unmodifiableList(proxies);
    }

    public synchronized ProxyEntry getActiveProxy() {
        ensureLoaded();
        if (!enabled || activeIndex < 0 || activeIndex >= proxies.size()) {
            return null;
        }
        return proxies.get(activeIndex);
    }

    public synchronized void setActiveIndex(int index) {
        if (index >= 0 && index < proxies.size()) {
            activeIndex = index;
            save();
        }
    }

    public synchronized void toggleEnabled() {
        ensureLoaded();
        enabled = !enabled;
        if (enabled && activeIndex < 0 && !proxies.isEmpty()) {
            activeIndex = 0;
        }
        save();
    }

    public synchronized void toggleRotateOnLaunch() {
        ensureLoaded();
        rotateOnLaunch = !rotateOnLaunch;
        save();
    }

    public synchronized ProxyEntry rotateRandom() {
        ensureLoaded();
        if (proxies.isEmpty()) {
            activeIndex = -1;
            return null;
        }
        if (proxies.size() == 1) {
            activeIndex = 0;
        } else {
            int next;
            do {
                next = ThreadLocalRandom.current().nextInt(proxies.size());
            } while (next == activeIndex);
            activeIndex = next;
        }
        save();
        return proxies.get(activeIndex);
    }

    public synchronized boolean addProxy(String raw) {
        ensureLoaded();
        ProxyEntry parsed = ProxyEntry.parse(raw);
        if (parsed == null) {
            return false;
        }
        if (!proxies.contains(parsed)) {
            proxies.add(parsed);
        }
        if (activeIndex < 0) {
            activeIndex = proxies.indexOf(parsed);
        }
        save();
        return true;
    }

    public synchronized void removeProxy(int index) {
        ensureLoaded();
        if (index < 0 || index >= proxies.size()) {
            return;
        }
        proxies.remove(index);
        if (proxies.isEmpty()) {
            activeIndex = -1;
        } else if (activeIndex >= proxies.size()) {
            activeIndex = proxies.size() - 1;
        }
        save();
    }

    public synchronized int importFromClipboard() {
        ensureLoaded();
        String text = null;
        try {
            Transferable transferable = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
            if (transferable != null && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                text = (String) transferable.getTransferData(DataFlavor.stringFlavor);
            }
        } catch (Throwable t) {
            LOGGER.warn("Failed to read clipboard for proxy import", t);
        }
        return importFromText(text);
    }

    public synchronized int importFromFile(File file) throws IOException {
        ensureLoaded();
        if (file == null || !file.isFile()) {
            return 0;
        }
        String content = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        return importFromText(content);
    }

    // parses newline, comma, semicolon, or whitespace separated proxy lists in bulk
    public synchronized int importFromText(String text) {
        ensureLoaded();
        if (StringUtils.isBlank(text)) {
            return 0;
        }
        int added = 0;
        for (String token : text.split("[\\r\\n,;\\s]+")) {
            ProxyEntry parsed = ProxyEntry.parse(token);
            if (parsed != null && !proxies.contains(parsed)) {
                proxies.add(parsed);
                added++;
            }
        }
        if (added > 0 && activeIndex < 0) {
            activeIndex = 0;
        }
        if (added > 0) {
            save();
        }
        return added;
    }

    public synchronized void clearAll() {
        ensureLoaded();
        proxies.clear();
        activeIndex = -1;
        enabled = false;
        save();
    }

    // performs an asynchronous tcp + socks5 greeting check so the ui never freezes while testing
    public CompletableFuture<String> testProxyAsync(ProxyEntry entry) {
        return CompletableFuture.supplyAsync(() -> {
            long start = System.currentTimeMillis();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(entry.getHost(), entry.getPort()), 4000);
                socket.setSoTimeout(4000);
                OutputStream out = socket.getOutputStream();
                InputStream in = socket.getInputStream();
                boolean hasAuth = StringUtils.isNotBlank(entry.getUsername());
                if (hasAuth) {
                    out.write(new byte[]{0x05, 0x02, 0x00, 0x02});
                } else {
                    out.write(new byte[]{0x05, 0x01, 0x00});
                }
                out.flush();
                int ver = in.read();
                int method = in.read();
                if (ver != 0x05 || (method & 0xFF) == 0xFF) {
                    return "ERR: not SOCKS5";
                }
                if (method == 0x02) {
                    byte[] u = entry.getUsername().getBytes(StandardCharsets.UTF_8);
                    byte[] p = (entry.getPassword() != null ? entry.getPassword() : "").getBytes(StandardCharsets.UTF_8);
                    byte[] authReq = new byte[3 + u.length + p.length];
                    authReq[0] = 0x01;
                    authReq[1] = (byte) u.length;
                    System.arraycopy(u, 0, authReq, 2, u.length);
                    authReq[2 + u.length] = (byte) p.length;
                    System.arraycopy(p, 0, authReq, 3 + u.length, p.length);
                    out.write(authReq);
                    out.flush();
                    int authVer = in.read();
                    int authStatus = in.read();
                    if (authVer != 0x01 || authStatus != 0x00) {
                        return "ERR: auth failed";
                    }
                }
                long rtt = System.currentTimeMillis() - start;
                return rtt + "ms OK";
            } catch (Exception e) {
                return "ERR: " + e.getClass().getSimpleName();
            }
        });
    }

    private File getProxiesFile() {
        return new File(Demise.INSTANCE.getMainDir(), "proxies.txt");
    }

    private File getSettingsFile() {
        return new File(Demise.INSTANCE.getMainDir(), "proxy_settings.txt");
    }

    private void load() {
        proxies.clear();
        File pFile = getProxiesFile();
        if (pFile.exists()) {
            try {
                for (String line : Files.readAllLines(pFile.toPath(), StandardCharsets.UTF_8)) {
                    ProxyEntry entry = ProxyEntry.parse(line);
                    if (entry != null && !proxies.contains(entry)) {
                        proxies.add(entry);
                    }
                }
            } catch (IOException e) {
                LOGGER.error("Failed to read proxies.txt", e);
            }
        }

        File sFile = getSettingsFile();
        if (sFile.exists()) {
            try {
                for (String line : Files.readAllLines(sFile.toPath(), StandardCharsets.UTF_8)) {
                    String[] parts = line.split("=", 2);
                    if (parts.length != 2) continue;
                    switch (parts[0].trim()) {
                        case "enabled":
                            enabled = Boolean.parseBoolean(parts[1].trim());
                            break;
                        case "rotateOnLaunch":
                            rotateOnLaunch = Boolean.parseBoolean(parts[1].trim());
                            break;
                        case "activeIndex":
                            activeIndex = Integer.parseInt(parts[1].trim());
                            break;
                        default:
                            break;
                    }
                }
            } catch (Exception e) {
                LOGGER.error("Failed to read proxy_settings.txt", e);
            }
        }
        if (proxies.isEmpty()) {
            activeIndex = -1;
        } else if (activeIndex < 0 || activeIndex >= proxies.size()) {
            activeIndex = 0;
        }
    }

    public synchronized void save() {
        try {
            File dir = Demise.INSTANCE.getMainDir();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            List<String> lines = new ArrayList<>(proxies.size());
            for (ProxyEntry entry : proxies) {
                lines.add(entry.serialize());
            }
            Files.write(getProxiesFile().toPath(), lines, StandardCharsets.UTF_8);

            List<String> settings = new ArrayList<>();
            settings.add("enabled=" + enabled);
            settings.add("rotateOnLaunch=" + rotateOnLaunch);
            settings.add("activeIndex=" + activeIndex);
            Files.write(getSettingsFile().toPath(), settings, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("Failed to save proxy configuration", e);
        }
    }

    @Getter
    public static final class ProxyEntry {
        private final String host;
        private final int port;
        private final String username;
        private final String password;

        public ProxyEntry(String host, int port, String username, String password) {
            this.host = host;
            this.port = port;
            this.username = username;
            this.password = password;
        }

        // accepts ip:port, ip:port:user:pass, or socks5://[user:pass@]ip:port
        public static ProxyEntry parse(String raw) {
            if (StringUtils.isBlank(raw)) {
                return null;
            }
            String s = raw.trim();
            if (s.startsWith("#")) {
                return null;
            }
            if (s.startsWith("socks5://")) {
                s = s.substring("socks5://".length());
            }
            String user = null;
            String pass = null;
            int atIdx = s.indexOf('@');
            if (atIdx > 0) {
                String authPart = s.substring(0, atIdx);
                s = s.substring(atIdx + 1);
                int colon = authPart.indexOf(':');
                if (colon >= 0) {
                    user = authPart.substring(0, colon);
                    pass = authPart.substring(colon + 1);
                } else {
                    user = authPart;
                }
            }
            String[] parts = s.split(":");
            if (parts.length == 2 || (parts.length == 4 && user == null)) {
                try {
                    String host = parts[0].trim();
                    int port = Integer.parseInt(parts[1].trim());
                    if (host.isEmpty() || port < 1 || port > 65535) {
                        return null;
                    }
                    if (parts.length == 4) {
                        user = parts[2].trim();
                        pass = parts[3];
                    }
                    return new ProxyEntry(host, port, user, pass);
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            return null;
        }

        public String serialize() {
            if (StringUtils.isNotBlank(username)) {
                return host + ":" + port + ":" + username + ":" + (password != null ? password : "");
            }
            return host + ":" + port;
        }

        public String displayLabel() {
            if (StringUtils.isNotBlank(username)) {
                return host + ":" + port + " (" + username + ")";
            }
            return host + ":" + port;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ProxyEntry)) return false;
            ProxyEntry that = (ProxyEntry) o;
            return port == that.port && host.equalsIgnoreCase(that.host)
                    && StringUtils.equals(username, that.username)
                    && StringUtils.equals(password, that.password);
        }

        @Override
        public int hashCode() {
            return (host.toLowerCase() + ":" + port).hashCode();
        }
    }
}

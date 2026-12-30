package wtf.demise.utils.network;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import wtf.demise.Demise;
import wtf.demise.features.modules.impl.visual.Cape;
import wtf.demise.features.modules.impl.visual.Cosmetics3D;
import wtf.demise.features.modules.impl.visual.HeadBadge;
import wtf.demise.features.values.impl.BoolValue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// background cosmetic and head-badge sync with hwid + sha256 proof-of-work authorization
public final class DemiseSyncClient {
    private static final String DEFAULT_BASE_URL = "https://www.colorwall.xyz/api";
    private static final long SYNC_INTERVAL_MS = 15000L;

    private static final Map<String, SyncedPlayer> syncedByUuid = new ConcurrentHashMap<>();
    private static final Map<String, SyncedPlayer> syncedByName = new ConcurrentHashMap<>();

    private static volatile boolean started = false;
    private static String cachedHwid;

    private DemiseSyncClient() {
    }

    public static final class SyncedPlayer {
        public final String uuid;
        public final String username;
        public final boolean headBadge;
        public final String cape;
        public final Set<String> cosmetics3d;

        private SyncedPlayer(String uuid, String username, boolean headBadge, String cape, Set<String> cosmetics3d) {
            this.uuid = uuid;
            this.username = username;
            this.headBadge = headBadge;
            this.cape = cape;
            this.cosmetics3d = cosmetics3d;
        }
    }

    public static synchronized void startIfNeeded() {
        if (started) {
            return;
        }
        started = true;
        Thread t = new Thread(DemiseSyncClient::syncLoop, "Demise-Sync-Worker");
        t.setDaemon(true);
        t.start();
    }

    public static SyncedPlayer getSyncedPlayer(EntityPlayer player) {
        if (player == null) {
            return null;
        }
        if (player.getUniqueID() != null) {
            SyncedPlayer byId = syncedByUuid.get(player.getUniqueID().toString().toLowerCase());
            if (byId != null) {
                return byId;
            }
        }
        return player.getName() != null ? syncedByName.get(player.getName().toLowerCase()) : null;
    }

    private static void syncLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Minecraft mc = Minecraft.getMinecraft();
                if (mc != null && mc.thePlayer != null && mc.theWorld != null && !mc.isSingleplayer()) {
                    performSync(mc);
                }
            } catch (Exception ex) {
                Demise.LOGGER.warn("demise sync cycle failed: {}", ex.getMessage());
            }

            try {
                Thread.sleep(SYNC_INTERVAL_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private static void performSync(Minecraft mc) throws Exception {
        String baseUrl = System.getProperty("demise.sync.url", DEFAULT_BASE_URL);
        String hwid = getHwid();

        // 1. request short-lived signed pow challenge
        String challengeRaw = httpGet(baseUrl + "/demise/challenge?hwid=" + hwid);
        JsonObject challenge = new JsonParser().parse(challengeRaw).getAsJsonObject();
        String nonce = challenge.get("nonce").getAsString();
        int difficulty = challenge.get("difficulty").getAsInt();
        long expiresAt = challenge.get("expiresAt").getAsLong();
        String sig = challenge.get("sig").getAsString();

        // 2. solve sha-256 proof-of-work puzzle off the render thread
        String solution = solvePow(nonce, hwid, difficulty);

        HeadBadge hb = Demise.INSTANCE.getModuleManager().getModule(HeadBadge.class);
        Cape capeMod = Demise.INSTANCE.getModuleManager().getModule(Cape.class);
        String capeName = (capeMod != null && capeMod.isEnabled() && capeMod.capeMode.is("Cosmetics"))
                ? capeMod.cosmeticsMode.get()
                : "";

        JsonArray active3d = new JsonArray();
        Cosmetics3D c3d = Demise.INSTANCE.getModuleManager().getModule(Cosmetics3D.class);
        if (c3d != null && c3d.isEnabled()) {
            for (Map.Entry<String, BoolValue> entry : c3d.toggles.entrySet()) {
                if (entry.getValue().get()) {
                    active3d.add(new com.google.gson.JsonPrimitive(entry.getKey()));
                }
            }
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("hwid", hwid);
        payload.addProperty("nonce", nonce);
        payload.addProperty("expiresAt", expiresAt);
        payload.addProperty("sig", sig);
        payload.addProperty("solution", solution);
        payload.addProperty("uuid", mc.thePlayer.getUniqueID().toString().toLowerCase());
        payload.addProperty("username", mc.thePlayer.getName());
        payload.addProperty("headBadge", hb != null && hb.isEnabled());
        payload.addProperty("cape", capeName);
        payload.add("cosmetics3d", active3d);

        String respRaw = httpPost(baseUrl + "/demise/sync", payload.toString());
        JsonObject resp = new JsonParser().parse(respRaw).getAsJsonObject();
        if (!resp.has("players")) {
            return;
        }

        syncedByUuid.clear();
        syncedByName.clear();
        JsonArray arr = resp.getAsJsonArray("players");
        for (JsonElement el : arr) {
            JsonObject p = el.getAsJsonObject();
            String uuid = p.get("uuid").getAsString().toLowerCase();
            String name = p.get("username").getAsString();
            boolean badge = p.get("headBadge").getAsBoolean();
            String cape = p.has("cape") ? p.get("cape").getAsString() : "";
            Set<String> c3dSet = new HashSet<>();
            if (p.has("cosmetics3d") && p.get("cosmetics3d").isJsonArray()) {
                for (JsonElement ce : p.getAsJsonArray("cosmetics3d")) {
                    c3dSet.add(ce.getAsString());
                }
            }
            SyncedPlayer sp = new SyncedPlayer(uuid, name, badge, cape, Collections.unmodifiableSet(c3dSet));
            syncedByUuid.put(uuid, sp);
            syncedByName.put(name.toLowerCase(), sp);
        }
    }

    private static String solvePow(String nonce, String hwid, int difficulty) throws Exception {
        StringBuilder prefixBuilder = new StringBuilder(difficulty);
        for (int i = 0; i < difficulty; i++) {
            prefixBuilder.append('0');
        }
        String prefix = prefixBuilder.toString();
        MessageDigest md = MessageDigest.getInstance("SHA-256");

        long counter = 0L;
        while (true) {
            String candidate = Long.toString(counter);
            byte[] hash = md.digest((nonce + ":" + hwid + ":" + candidate).getBytes(StandardCharsets.UTF_8));
            String hex = toHex(hash);
            if (hex.startsWith(prefix)) {
                return candidate;
            }
            counter++;
        }
    }

    private static String getHwid() throws Exception {
        if (cachedHwid != null) {
            return cachedHwid;
        }
        String raw = System.getProperty("os.name", "") + "|"
                + System.getProperty("os.arch", "") + "|"
                + System.getProperty("user.name", "") + "|"
                + System.getenv("COMPUTERNAME") + "|"
                + Runtime.getRuntime().availableProcessors();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
        cachedHwid = toHex(hash);
        return cachedHwid;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(4000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        return readResponse(conn);
    }

    private static String httpPost(String urlStr, String json) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(4000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        conn.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return readResponse(conn);
    }

    private static String readResponse(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                code >= 400 ? conn.getErrorStream() : conn.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            if (code >= 400) {
                throw new IllegalStateException("HTTP " + code + ": " + sb);
            }
            return sb.toString();
        }
    }
}

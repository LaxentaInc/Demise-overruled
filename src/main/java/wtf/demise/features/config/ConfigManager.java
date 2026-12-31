package wtf.demise.features.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.Getter;
import lombok.Setter;
import wtf.demise.Demise;
import wtf.demise.features.config.impl.ModuleConfig;
import wtf.demise.features.config.impl.WidgetConfig;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

@Getter
public class ConfigManager {
    private static final String BUILTIN_PRESET_NAME = "GoodConfig";
    private static final String BUILTIN_PRESET_RESOURCE = "/assets/minecraft/demise/configs/GoodConfig.json";

    private final ModuleConfig setting = new ModuleConfig("default");
    private final WidgetConfig elements = new WidgetConfig("elements");

    private static final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    @Getter
    @Setter
    private String currentConfig = "default";

    public ConfigManager() {
        ensureBuiltInConfigs();
        loadConfigs();
    }

    public boolean isBuiltInPreset(String rawName) {
        String name = sanitizeConfigName(rawName);
        return BUILTIN_PRESET_NAME.equalsIgnoreCase(name);
    }

    // always ensure the built-in GoodConfig preset exists and stays read-only for every player
    public void ensureBuiltInConfigs() {
        File target = new File(Demise.INSTANCE.getMainDir(), BUILTIN_PRESET_NAME + ".json");
        try (InputStream in = ConfigManager.class.getResourceAsStream(BUILTIN_PRESET_RESOURCE)) {
            if (in != null) {
                Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                Demise.LOGGER.info("Installed built-in preset config: {}", BUILTIN_PRESET_NAME);
            }
        } catch (Exception e) {
            Demise.LOGGER.warn("Failed to install built-in preset config: {}", BUILTIN_PRESET_NAME, e);
        }
    }

    public boolean loadConfig(Config config) {
        if (config == null) {
            Demise.LOGGER.warn("Attempted to load a null configuration.");
            return false;
        }

        try (InputStream in = new FileInputStream(config.getFile())) {
            // strip byte order mark if present to prevent parser crash
            byte[] bom = new byte[3];
            int read = in.read(bom, 0, 3);
            InputStream targetStream = in;
            if (read == 3 && bom[0] == (byte) 0xEF && bom[1] == (byte) 0xBB && bom[2] == (byte) 0xBF) {
                // bom skipped
            } else if (read > 0) {
                byte[] rest = new byte[read];
                System.arraycopy(bom, 0, rest, 0, read);
                targetStream = new SequenceInputStream(new ByteArrayInputStream(rest), in);
            }
            try (Reader reader = new InputStreamReader(targetStream, StandardCharsets.UTF_8)) {
                JsonParser parser = new JsonParser();
                JsonObject jsonObject = parser.parse(reader).getAsJsonObject();
                config.loadConfig(jsonObject);
                Demise.LOGGER.info("Loaded config: {}", config.getName());
                return true;
            }
        } catch (Exception e) {
            Demise.LOGGER.error("Failed to load config: {}", config.getName(), e);
            return false;
        }
    }

    public boolean loadOnlineConfig(Config config, JsonObject jsonObject) {
        if (config == null || jsonObject == null) {
            Demise.LOGGER.warn("Config or JsonObject is null. Cannot load online config.");
            return false;
        }

        try {
            config.loadConfig(jsonObject);
            Demise.LOGGER.info("Loaded online config: {}", config.getName());
            return true;
        } catch (Exception e) {
            Demise.LOGGER.error("Failed to load online config: {}", config.getName(), e);
            return false;
        }
    }

    public boolean saveConfig(Config config) {
        if (config == null) {
            Demise.LOGGER.warn("Attempted to save a null configuration.");
            return false;
        }

        JsonObject jsonObject = config.saveConfig();
        String jsonString = gson.toJson(jsonObject);

        try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(config.getFile()), StandardCharsets.UTF_8)) {
            writer.write(jsonString);
            Demise.LOGGER.info("Saved config: {}", config.getName());
            return true;
        } catch (Exception e) {
            Demise.LOGGER.error("Failed to save config: {}", config.getName(), e);
            return false;
        }
    }

    public String sanitizeConfigName(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (cleaned.endsWith(".json")) {
            cleaned = cleaned.substring(0, cleaned.length() - 5);
        }
        if (cleaned.equalsIgnoreCase("elements")) {
            return "";
        }
        return cleaned;
    }

    public boolean saveConfigByName(String rawName) {
        String name = sanitizeConfigName(rawName);
        if (name.isEmpty() || isBuiltInPreset(name)) {
            return false;
        }
        boolean saved = saveConfig(new ModuleConfig(name));
        if (saved) {
            currentConfig = name;
            saveConfig(elements);
        }
        return saved;
    }

    public boolean loadConfigByName(String rawName) {
        String name = sanitizeConfigName(rawName);
        if (name.isEmpty()) {
            return false;
        }
        boolean loaded = loadConfig(new ModuleConfig(name));
        if (loaded) {
            currentConfig = name;
        }
        return loaded;
    }

    public boolean deleteConfigByName(String rawName) {
        String name = sanitizeConfigName(rawName);
        if (name.isEmpty() || "default".equalsIgnoreCase(name) || isBuiltInPreset(name)) {
            return false;
        }
        File file = new File(Demise.INSTANCE.getMainDir(), name + ".json");
        if (!file.exists()) {
            return false;
        }
        boolean deleted = file.delete();
        if (deleted && name.equalsIgnoreCase(currentConfig)) {
            currentConfig = "default";
        }
        return deleted;
    }

    public boolean saveCurrentConfig() {
        String target = (currentConfig == null || currentConfig.isEmpty() || isBuiltInPreset(currentConfig))
                ? "default"
                : currentConfig;
        return saveConfigByName(target);
    }

    public void saveConfigs() {
        if (!saveConfig(setting)) {
            Demise.LOGGER.warn("Failed to save setting config.");
        }
        if (!saveConfig(elements)) {
            Demise.LOGGER.warn("Failed to save elements config.");
        }
    }

    public void loadConfigs() {
        if (!loadConfig(setting)) {
            Demise.LOGGER.warn("Failed to load setting config.");
        }
        if (!loadConfig(elements)) {
            Demise.LOGGER.warn("Failed to load elements config.");
        }
    }

    public List<String> getConfigList() {
        File directory = Demise.INSTANCE.getMainDir();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) {
            return List.of();
        }

        return Arrays.stream(files)
                .filter(File::isFile)
                .map(file -> file.getName().replace(".json", ""))
                .filter(name -> !name.equalsIgnoreCase("elements"))
                .sorted(Comparator.comparingInt((String n) -> {
                    if (n.equalsIgnoreCase("default")) return 0;
                    if (n.equalsIgnoreCase(BUILTIN_PRESET_NAME)) return 1;
                    return 2;
                }).thenComparing(n -> n.toLowerCase(Locale.US)))
                .collect(Collectors.toList());
    }
}

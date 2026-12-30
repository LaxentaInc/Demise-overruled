package wtf.demise;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

// self-installer entrypoint when user double-clicks the built demise jar directly
public final class InstallerMain {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private InstallerMain() {
    }

    public static void main(String[] args) {
        try {
            if (!GraphicsEnvironment.isHeadless()) {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            }
        } catch (Exception ignored) {
        }

        try {
            Path minecraftDir = resolveMinecraftDir();
            Path versionDir = minecraftDir.resolve("versions").resolve("demise");
            Files.createDirectories(versionDir);

            File selfFile = new File(InstallerMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!selfFile.isFile()) {
                throw new IllegalStateException("installer must be run from the compiled demise jar");
            }

            Path targetJar = versionDir.resolve("demise.jar").toAbsolutePath().normalize();
            Path selfPath = selfFile.toPath().toAbsolutePath().normalize();
            if (!selfPath.equals(targetJar)) {
                Files.copy(selfPath, targetJar, StandardCopyOption.REPLACE_EXISTING);
            }

            Path targetJson = versionDir.resolve("demise.json");
            try (InputStream in = InstallerMain.class.getResourceAsStream("/demise.json")) {
                if (in == null) {
                    throw new IllegalStateException("bundled /demise.json not found inside jar");
                }
                Files.copy(in, targetJson, StandardCopyOption.REPLACE_EXISTING);
            }

            boolean profileRegistered = registerLauncherProfile(minecraftDir);

            String msg = "Demise installed cleanly to:\n" + versionDir + "\n\n"
                    + (profileRegistered
                    ? "Registered the 'demise' profile in your Minecraft Launcher.\nRestart the Minecraft Launcher if it was open and hit Play!"
                    : "In Minecraft Launcher -> Installations -> New installation -> select 'release demise'.\n(Note: Modpack-only launchers like Millida/CurseForge do not read .minecraft/versions; use Official Launcher, Prism, or HMCL.)");
            System.out.println(msg);
            if (!GraphicsEnvironment.isHeadless()) {
                JOptionPane.showMessageDialog(null, msg, "Demise Installer", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (Exception e) {
            e.printStackTrace();
            String err = "Failed to install Demise:\n" + e.getMessage();
            if (!GraphicsEnvironment.isHeadless()) {
                JOptionPane.showMessageDialog(null, err, "Demise Installer Error", JOptionPane.ERROR_MESSAGE);
            }
            System.exit(1);
        }
    }

    // add or update the demise profile in vanilla launcher_profiles.json so it appears immediately in Play
    private static boolean registerLauncherProfile(Path minecraftDir) {
        String[] profileFiles = new String[]{"launcher_profiles.json", "launcher_profiles_microsoft_store.json"};
        boolean updatedAny = false;

        for (String fileName : profileFiles) {
            Path profilePath = minecraftDir.resolve(fileName);
            if (!Files.isRegularFile(profilePath)) {
                continue;
            }
            try {
                String raw = Files.readString(profilePath, StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
                JsonObject profiles = root.has("profiles") && root.get("profiles").isJsonObject()
                        ? root.getAsJsonObject("profiles")
                        : new JsonObject();

                JsonObject demiseProfile = profiles.has("demise") && profiles.get("demise").isJsonObject()
                        ? profiles.getAsJsonObject("demise")
                        : new JsonObject();
                demiseProfile.addProperty("name", "demise");
                demiseProfile.addProperty("type", "custom");
                demiseProfile.addProperty("lastVersionId", "demise");
                if (!demiseProfile.has("icon")) {
                    demiseProfile.addProperty("icon", "Obsidian");
                }

                profiles.add("demise", demiseProfile);
                root.add("profiles", profiles);
                root.addProperty("selectedProfile", "demise");

                Files.writeString(profilePath, GSON.toJson(root), StandardCharsets.UTF_8);
                updatedAny = true;
            } catch (Exception e) {
                System.err.println("failed to update " + profilePath + ": " + e.getMessage());
                e.printStackTrace();
            }
        }
        return updatedAny;
    }

    private static Path resolveMinecraftDir() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String home = System.getProperty("user.home", ".");
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            return Path.of(appData != null && !appData.isEmpty() ? appData : home, ".minecraft");
        }
        if (os.contains("mac")) {
            return Path.of(home, "Library", "Application Support", "minecraft");
        }
        return Path.of(home, ".minecraft");
    }
}

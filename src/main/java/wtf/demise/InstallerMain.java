package wtf.demise;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

// self-installer entrypoint when user double-clicks the built demise jar directly
public final class InstallerMain {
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

            String msg = "Demise installed cleanly to:\n" + versionDir + "\n\nOpen your Minecraft launcher and select the 'demise' profile.";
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

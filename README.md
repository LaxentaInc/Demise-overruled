# Demise OverRuled. 

- A Modern Minecraft utility client based around bypassing annoying anticheats. 
- The code is opensource under AGPL-3, and releases are Automated (if any present).
![alt text](image-3.png)
![alt text](image-2.png)
![alt text](image-1.png)
![alt text](image.png)
---
- Simply get the Automated build on the organisation <3

# How to install the client? (1-Click Installer)

## Download the latest release from: https://github.com/Colorwall/demise-releases/releases

1. Download **demise-1.8.9-all.jar**.
2. **Double-click it** (or run java -jar demise-1.8.9-all.jar).
   * It will automatically copy demise.jar and demise.json into .minecraft/versions/demise/ (%appdata%\.minecraft\versions\demise\ on Windows, ~/Library/Application Support/minecraft/versions/demise/ on macOS, ~/.minecraft/versions/demise/ on Linux).
3. Open your Minecraft launcher (Vanilla, Prism, HMCL, etc.) and launch the **demise** profile!

<details>
<summary>Manual / Mobile (PojavLauncher) Installation</summary>

If you prefer installing manually or are on mobile (PojavLauncher):
1. Download demise-1.8.9-all.jar (rename it to demise.jar) and demise.json from the release page.
2. Press WIN + R and paste %appdata%/.minecraft/versions, then create a folder named demise.
3. Put both demise.jar and demise.json inside ersions/demise/ and select demise in your launcher.

</details>



## Useless for installation, ignore.
```powershell
.\gradlew shadowJar '-Dorg.gradle.java.home=C:\Program Files\JetBrains\IntelliJ IDEA 2025.3.1.1\jbr'
```
*(Note: Adjust `-Dorg.gradle.java.home` to point to your local JDK 17 directory if needed).*

4) The output `.jar` will be created at:
   `build/libs/demise-1.8.9-all.jar`

5) **Automated Build & Deploy Command (PowerShell)**:
   You can run this PowerShell script to automatically build and copy the compiled `.jar` straight into your `.minecraft` versions folder:

```powershell
.\gradlew shadowJar '-Dorg.gradle.java.home=C:\Program Files\JetBrains\IntelliJ IDEA 2025.3.1.1\jbr'
if ($LASTEXITCODE -eq 0) {
    $versionDir = "$env:APPDATA\.minecraft\versions\demise"
    Copy-Item -Path "build\libs\demise-1.8.9-all.jar" -Destination "$versionDir\demise.jar" -Force
    Write-Output "Successfully compiled and copied to .minecraft"
} else {
    Write-Output "Build failed."
}
```

### Quick launch & developer run (instant execution)
Instead of building the full JAR and copying it to `.minecraft`, you can launch Demise **directly from the terminal in 2 seconds**:

```powershell
.\gradlew runClient '-Dorg.gradle.java.home=C:\Program Files\JetBrains\IntelliJ IDEA 2025.3.1.1\jbr'
.\gradlew runClient '-Dorg.gradle.java.home=C:\Program Files\JetBrains\IntelliJ IDEA 2025.3.1.1\jbr'
```
*When you make code changes, Gradle will only recompile the modified file incrementally and boot the client immediately!*

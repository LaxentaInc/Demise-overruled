package wtf.demise.gui.altmanager.repository;

import lombok.Getter;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjglx.Sys;
import org.lwjglx.input.Keyboard;
import wtf.demise.Demise;
import wtf.demise.gui.altmanager.mslogin.MicrosoftAuthCallback;
import wtf.demise.gui.altmanager.repository.credential.AltCredential;
import wtf.demise.gui.altmanager.repository.credential.MicrosoftAltCredential;
import wtf.demise.gui.altmanager.utils.Checks;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.render.RoundedUtils;
import wtf.demise.utils.render.shader.impl.MainMenu;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import static net.minecraft.util.EnumChatFormatting.RED;
import static wtf.demise.utils.misc.StringUtils.FakerMode;

public final class GuiAddAlt extends GuiScreen {

    private final AltRepositoryGUI gui;
    @Getter
    private GuiGroupAltLogin groupAltInfo;
    private final BiConsumer<GuiAddAlt, ? super AltCredential> consumer;

    private final String addAltButtonName;
    private final String title;

    private GuiTextField passwordField;
    private GuiTextField usernameField;
    private GuiButton fakerMode;
    private FakerMode currFMode = FakerMode.NORMAL;

    public GuiAddAlt(@NotNull AltRepositoryGUI gui, @NotNull String addAltButtonName, @NotNull String title, @NotNull BiConsumer<GuiAddAlt, ? super AltCredential> consumer) {
        this.gui = gui;
        this.addAltButtonName = addAltButtonName;
        this.title = title;
        this.consumer = consumer;
    }

    @Override
    public void initGui() {
        this.groupAltInfo = new GuiGroupAltLogin(this, title);

        int cardW = 250;
        int cardH = 218;
        int cardX = (width - cardW) / 2;
        int cardY = Math.max(12, (height - cardH) / 2);
        int innerX = cardX + 15;
        int innerW = cardW - 30;
        int halfW = (innerW - 6) / 2;

        List<GuiButton> buttonList = this.buttonList;
        buttonList.clear();
        buttonList.add(new GuiButton(3, innerX, cardY + 104, halfW, 20, "Generate"));
        buttonList.add(fakerMode = new GuiButton(5, innerX + halfW + 6, cardY + 104, halfW, 20, "Faker: " + currFMode.name()));
        buttonList.add(new GuiButton(6, innerX, cardY + 130, halfW, 20, "Paste Clip"));
        buttonList.add(new GuiButton(4, innerX + halfW + 6, cardY + 130, halfW, 20, "Microsoft"));
        buttonList.add(new GuiButton(0, innerX, cardY + 158, innerW, 20, addAltButtonName));
        buttonList.add(new GuiButton(1, innerX, cardY + 184, innerW, 20, "Back"));

        this.usernameField = new GuiTextField(0, mc.fontRendererObj, innerX, cardY + 46, innerW, 20);
        this.passwordField = new GuiTextField(1, mc.fontRendererObj, innerX, cardY + 74, innerW, 20);
        this.usernameField.setMaxStringLength(128);
        this.passwordField.setMaxStringLength(128);
        usernameField.setFocused(true);

        Keyboard.enableRepeatEvents(true);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        MainMenu.draw(Demise.INSTANCE.getStartTimeLong());
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(-1f, -1f);
        GL11.glVertex2f(-1f, 1f);
        GL11.glVertex2f(1f, 1f);
        GL11.glVertex2f(1f, -1f);
        GL11.glEnd();
        GL20.glUseProgram(0);

        int cardW = 250;
        int cardH = 218;
        int cardX = (width - cardW) / 2;
        int cardY = Math.max(12, (height - cardH) / 2);
        RoundedUtils.drawRound(cardX, cardY, cardW, cardH, 10, new Color(18, 18, 22, 215));

        if (this.title != null) {
            Fonts.interSemiBold.get(20).drawString(this.title,
                    cardX + (cardW - Fonts.interSemiBold.get(20).getStringWidth(this.title)) / 2.0F,
                    cardY + 10,
                    -1);
        }

        // only draw status when there is an active message (error, clipboard paste, or auth update)
        String status = groupAltInfo.getStatusText();
        if (!StringUtils.isBlank(status)) {
            Fonts.interMedium.get(15).drawString(status,
                    cardX + (cardW - Fonts.interMedium.get(15).getStringWidth(status)) / 2.0F,
                    cardY + 28,
                    0xFFBBBBBB);
        }

        usernameField.drawTextBox();
        passwordField.drawTextBox();

        if (StringUtils.isBlank(usernameField.getText()) && !usernameField.isFocused()) {
            mc.fontRendererObj.drawStringWithShadow("Username / Email (or user:pass)", usernameField.xPosition + 4, usernameField.yPosition + 6, 0xFF888888);
        }

        if (StringUtils.isBlank(passwordField.getText()) && !passwordField.isFocused()) {
            mc.fontRendererObj.drawStringWithShadow("Password (empty = Cracked)", passwordField.xPosition + 4, passwordField.yPosition + 6, 0xFF888888);
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^(?:[a-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[a-z0-9!#$%&'*+/=?^_`{|}~-]+)*|\"(?:[\\x01-\\x08\\x0b\\x0c\\x0e-\\x1f\\x21\\x23-\\x5b\\x5d-\\x7f]|\\\\[\\x01-\\x09\\x0b\\x0c\\x0e-\\x7f])*\")@(?:(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)+[a-z0-9](?:[a-z0-9-]*[a-z0-9])?|\\[(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?|[a-z0-9-]*[a-z0-9]:(?:[\\x01-\\x08\\x0b\\x0c\\x0e-\\x1f\\x21-\\x5a\\x53-\\x7f]|\\\\[\\x01-\\x09\\x0b\\x0c\\x0e-\\x7f])+)])$"
    );

    static boolean isEmail(@NotNull String email) {
        Checks.notBlank(email, "email");
        return EMAIL_PATTERN.matcher(email).matches();
    }

    private void add_login() {
        try {
            String userText = usernameField.getText().trim();
            String passText = passwordField.getText();
            if (userText.isEmpty()) {
                groupAltInfo.updateStatus(RED + "Enter a username or email");
                return;
            }

            // auto-split pasted user:pass combos entered directly into the username box
            int colon = userText.indexOf(':');
            if (colon > 0 && StringUtils.isBlank(passText)) {
                passText = userText.substring(colon + 1);
                userText = userText.substring(0, colon).trim();
                usernameField.setText(userText);
                passwordField.setText(passText);
            }

            AltCredential altCredential = new AltCredential(userText, StringUtils.isBlank(passText) ? null : passText);
            String login = altCredential.getLogin();

            if (altCredential.getPassword() == null) {
                if (!login.matches("^[a-zA-Z0-9_]+$")) {
                    groupAltInfo.updateStatus(RED + "Invalid characters in username");
                    return;
                }

                if (login.length() > 16) {
                    groupAltInfo.updateStatus(RED + "Username is too long");
                    return;
                }
            } else if (!isEmail(login)) {
                groupAltInfo.updateStatus(RED + "Invalid e-mail");
                return;
            }

            consumer.accept(this, altCredential);
        } catch (Exception e) {
            e.printStackTrace();
            groupAltInfo.updateStatus(RED + "Error: " + e.getMessage());
        }
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        switch (button.id) {
            case 0:
                add_login();
                break;
            case 1:
                mc.displayGuiScreen(gui);
                break;
            case 4:
                final MicrosoftAuthCallback callback = new MicrosoftAuthCallback();

                CompletableFuture<MicrosoftAltCredential> future = callback.start((s, o) -> groupAltInfo.updateStatus(String.format(s, o[0])));

                Sys.openURL(MicrosoftAuthCallback.url);

                future.whenCompleteAsync((o, t) -> mc.addScheduledTask(() -> {
                    if (t != null) {
                        groupAltInfo.updateStatus(RED + t.getClass().getSimpleName() + ": " + t.getMessage());
                        t.printStackTrace();
                    } else {
                        groupAltInfo.updateStatus("Done");
                        consumer.accept(this, o);
                    }
                }));
                break;
            case 6:
                AltCredential clip = getDataFromClipboard();
                if (clip != null) {
                    usernameField.setText(clip.getLogin());
                    passwordField.setText(clip.getPassword() != null ? clip.getPassword() : "");
                    groupAltInfo.updateStatus("Pasted from clipboard");
                } else {
                    groupAltInfo.updateStatus(RED + "Clipboard has no user:pass");
                }
                break;
            case 3:
                usernameField.setText(wtf.demise.utils.misc.StringUtils.randomName(currFMode));
                passwordField.setText("");
                break;
            case 5:
                currFMode = FakerMode.values()[(currFMode.ordinal() + 1) % FakerMode.values().length];
                fakerMode.displayString = "Faker: " + currFMode.name();
                break;
        }
    }

    @Override
    protected void keyTyped(char character, int key) {
        if (key == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(gui);
            return;
        }
        if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            add_login();
            return;
        }
        if (key == Keyboard.KEY_TAB) {
            if (usernameField.isFocused()) {
                usernameField.setFocused(false);
                passwordField.setFocused(true);
            } else {
                usernameField.setFocused(true);
                passwordField.setFocused(false);
            }
            return;
        }

        usernameField.textboxKeyTyped(character, key);
        passwordField.textboxKeyTyped(character, key);
    }

    @Override
    public void mouseClicked(int x2, int y2, int button) {
        try {
            super.mouseClicked(x2, y2, button);
        } catch (Throwable t) {
            Demise.LOGGER.warn(t);
        }

        usernameField.mouseClicked(x2, y2, button);
        passwordField.mouseClicked(x2, y2, button);
    }

    private @Nullable AltCredential getDataFromClipboard() {
        String s = null;

        try {
            Transferable transferable = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);

            if (transferable != null && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                s = ((String) transferable.getTransferData(DataFlavor.stringFlavor)).trim();
            }
        } catch (Throwable ignored) {
        }

        if (s == null) {
            return null;
        }

        int index = s.indexOf(':');
        return index == -1
                ? s.endsWith("@alt.com") ? new AltCredential(s, null) : null
                : new AltCredential(s.substring(0, index), s.substring(index + 1));
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
    }
}
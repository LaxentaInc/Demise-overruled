package wtf.demise.gui.altmanager.proxy;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.util.MathHelper;
import org.apache.commons.lang3.StringUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.gui.altmanager.repository.AltRepositoryGUI;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RoundedUtils;
import wtf.demise.utils.render.shader.impl.MainMenu;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.util.List;
import java.util.concurrent.CompletableFuture;

// built-in socks5 proxy manager screen accessible from AltRepositoryGUI
public final class GuiProxyManager extends GuiScreen {
    private final AltRepositoryGUI parent;
    private GuiTextField inputField;
    private GuiButton toggleBtn;
    private GuiButton launchRotateBtn;
    private String statusText = "";
    private int statusColor = 0xFFBBBBBB;
    private int scrollOffset = 0;

    private static final int CARD_W = 320;
    private static final int CARD_H = 266;
    private static final int VISIBLE_ROWS = 5;

    public GuiProxyManager(AltRepositoryGUI parent) {
        this.parent = parent;
        ProxyManager.INSTANCE.ensureLoaded();
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        this.buttonList.clear();

        int cardX = (width - CARD_W) / 2;
        int cardY = Math.max(10, (height - CARD_H) / 2);
        int innerX = cardX + 14;
        int innerW = CARD_W - 28;

        this.inputField = new GuiTextField(0, mc.fontRendererObj, innerX, cardY + 42, innerW - 134, 20);
        this.inputField.setMaxStringLength(512);
        this.inputField.setFocused(true);

        this.buttonList.add(new GuiButton(1, innerX + innerW - 130, cardY + 42, 38, 20, "Add"));
        this.buttonList.add(new GuiButton(2, innerX + innerW - 89, cardY + 42, 43, 20, "Paste"));
        this.buttonList.add(new GuiButton(9, innerX + innerW - 43, cardY + 42, 43, 20, "File"));

        int col3W = (innerW - 8) / 3;
        int row1Y = cardY + 188;
        int row2Y = cardY + 212;
        int row3Y = cardY + 236;

        this.buttonList.add(toggleBtn = new GuiButton(3, innerX, row1Y, col3W, 20, getToggleLabel()));
        this.buttonList.add(launchRotateBtn = new GuiButton(4, innerX + col3W + 4, row1Y, col3W, 20, getRotateLabel()));
        this.buttonList.add(new GuiButton(5, innerX + (col3W + 4) * 2, row1Y, col3W, 20, "Rotate Now"));

        this.buttonList.add(new GuiButton(6, innerX, row2Y, col3W, 20, "Test Ping"));
        this.buttonList.add(new GuiButton(7, innerX + col3W + 4, row2Y, col3W, 20, "Remove"));
        this.buttonList.add(new GuiButton(0, innerX + (col3W + 4) * 2, row2Y, col3W, 20, "Back"));

        this.buttonList.add(new GuiButton(8, innerX, row3Y, innerW, 20, "Clear List"));
    }

    private String getToggleLabel() {
        return "Proxy: " + (ProxyManager.INSTANCE.isEnabled() ? "ON" : "OFF");
    }

    private String getRotateLabel() {
        return "Startup: " + (ProxyManager.INSTANCE.isRotateOnLaunch() ? "ROT" : "FIX");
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

        int cardX = (width - CARD_W) / 2;
        int cardY = Math.max(10, (height - CARD_H) / 2);
        int innerX = cardX + 14;
        int innerW = CARD_W - 28;

        RoundedUtils.drawRound(cardX, cardY, CARD_W, CARD_H, 10, new Color(18, 18, 22, 220));

        String title = "SOCKS5 Proxy Manager";
        Fonts.interSemiBold.get(20).drawString(title, cardX + (CARD_W - Fonts.interSemiBold.get(20).getStringWidth(title)) / 2f, cardY + 10, -1);

        ProxyManager.ProxyEntry active = ProxyManager.INSTANCE.getActiveProxy();
        String sub = active != null
                ? "Active: " + active.displayLabel()
                : (ProxyManager.INSTANCE.isEnabled() ? "Enabled (no proxy selected)" : "Direct Connection (Proxy OFF)");
        if (!StringUtils.isBlank(statusText)) {
            sub = statusText;
        }
        int subColor = !StringUtils.isBlank(statusText) ? statusColor : (active != null ? 0xFF7CE88C : 0xFFAAAAAA);
        Fonts.interMedium.get(14).drawString(sub, cardX + (CARD_W - Fonts.interMedium.get(14).getStringWidth(sub)) / 2f, cardY + 26, subColor);

        inputField.drawTextBox();
        if (StringUtils.isBlank(inputField.getText()) && !inputField.isFocused()) {
            mc.fontRendererObj.drawStringWithShadow("ip:port or ip:port:user:pass", inputField.xPosition + 4, inputField.yPosition + 6, 0xFF888888);
        }

        // draw proxy list box
        int listY = cardY + 68;
        int listH = 114;
        RoundedUtils.drawRound(innerX, listY, innerW, listH, 6, new Color(10, 10, 14, 180));

        List<ProxyManager.ProxyEntry> list = ProxyManager.INSTANCE.getProxies();
        if (list.isEmpty()) {
            String empty = "No proxies saved. Paste or add one above.";
            Fonts.interMedium.get(14).drawString(empty, innerX + (innerW - Fonts.interMedium.get(14).getStringWidth(empty)) / 2f, listY + 50, 0xFF777777);
        } else {
            int wheel = Mouse.getDWheel();
            if (wheel != 0 && MouseUtils.isHovered(innerX, listY, innerW, listH, mouseX, mouseY)) {
                scrollOffset = MathHelper.clamp_int(scrollOffset + (wheel < 0 ? 1 : -1), 0, Math.max(0, list.size() - VISIBLE_ROWS));
            }
            scrollOffset = MathHelper.clamp_int(scrollOffset, 0, Math.max(0, list.size() - VISIBLE_ROWS));

            int activeIdx = ProxyManager.INSTANCE.getActiveIndex();
            int end = Math.min(list.size(), scrollOffset + VISIBLE_ROWS);
            for (int i = scrollOffset; i < end; i++) {
                int rowIdx = i - scrollOffset;
                int ry = listY + 4 + rowIdx * 21;
                boolean isSel = i == activeIdx;
                boolean hovered = MouseUtils.isHovered(innerX + 4, ry, innerW - 8, 19, mouseX, mouseY);
                Color rowBg = isSel ? new Color(60, 130, 220, 140) : (hovered ? new Color(45, 45, 58, 160) : new Color(26, 26, 34, 140));
                RoundedUtils.drawRound(innerX + 4, ry, innerW - 8, 19, 4, rowBg);

                String label = (i + 1) + ". " + list.get(i).displayLabel();
                Fonts.interMedium.get(15).drawString(label, innerX + 10, ry + 5, isSel ? -1 : 0xFFCCCCCC);
                if (isSel) {
                    String tag = ProxyManager.INSTANCE.isEnabled() ? "ACTIVE" : "SELECTED";
                    Fonts.interSemiBold.get(12).drawString(tag, innerX + innerW - Fonts.interSemiBold.get(12).getStringWidth(tag) - 10, ry + 6, 0xFF9DF5A8);
                }
            }
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        switch (button.id) {
            case 0:
                mc.displayGuiScreen(parent);
                break;
            case 1:
                int addedFromBox = ProxyManager.INSTANCE.importFromText(inputField.getText());
                if (addedFromBox > 0) {
                    inputField.setText("");
                    setStatus("Added " + addedFromBox + " prox" + (addedFromBox == 1 ? "y" : "ies"), 0xFF7CE88C);
                } else {
                    setStatus("Invalid format (use ip:port or ip:port:user:pass)", 0xFFFF7070);
                }
                break;
            case 2:
                int count = ProxyManager.INSTANCE.importFromClipboard();
                if (count > 0) {
                    setStatus("Imported " + count + " prox" + (count == 1 ? "y" : "ies") + " from clipboard", 0xFF7CE88C);
                } else {
                    setStatus("No valid proxies found in clipboard", 0xFFFF7070);
                }
                break;
            case 9:
                setStatus("Choose a proxy .txt file...", 0xFFE8D57C);
                CompletableFuture.runAsync(() -> {
                    try {
                        JFileChooser chooser = new JFileChooser() {
                            @Override
                            protected JDialog createDialog(Component parent) throws HeadlessException {
                                JDialog dialog = super.createDialog(parent);
                                dialog.setModal(true);
                                dialog.setAlwaysOnTop(true);
                                return dialog;
                            }
                        };
                        chooser.setFileFilter(new FileNameExtensionFilter("Text files (*.txt)", "txt"));
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            File chosen = chooser.getSelectedFile();
                            int imported = ProxyManager.INSTANCE.importFromFile(chosen);
                            mc.addScheduledTask(() -> {
                                if (imported > 0) {
                                    setStatus("Imported " + imported + " proxies from " + chosen.getName(), 0xFF7CE88C);
                                } else {
                                    setStatus("No valid proxies found in " + chosen.getName(), 0xFFFF7070);
                                }
                            });
                        } else {
                            mc.addScheduledTask(() -> setStatus("File import cancelled", 0xFFAAAAAA));
                        }
                    } catch (Exception e) {
                        Demise.LOGGER.error("Failed to import proxy file", e);
                        mc.addScheduledTask(() -> setStatus("Import failed: " + e.getMessage(), 0xFFFF7070));
                    }
                });
                break;
            case 3:
                ProxyManager.INSTANCE.toggleEnabled();
                toggleBtn.displayString = getToggleLabel();
                setStatus(ProxyManager.INSTANCE.isEnabled() ? "Proxy routing enabled" : "Proxy routing disabled", 0xFFCCCCCC);
                break;
            case 4:
                ProxyManager.INSTANCE.toggleRotateOnLaunch();
                launchRotateBtn.displayString = getRotateLabel();
                setStatus(ProxyManager.INSTANCE.isRotateOnLaunch() ? "Rotates proxy on every launch" : "Keeps fixed proxy on launch", 0xFFCCCCCC);
                break;
            case 5:
                ProxyManager.ProxyEntry rotated = ProxyManager.INSTANCE.rotateRandom();
                if (rotated != null) {
                    ProxyManager.INSTANCE.setEnabled(true);
                    ProxyManager.INSTANCE.save();
                    toggleBtn.displayString = getToggleLabel();
                    setStatus("Rotated & Active -> " + rotated.displayLabel(), 0xFF7CE88C);
                } else {
                    setStatus("Add proxies first to rotate", 0xFFFF7070);
                }
                break;
            case 6:
                List<ProxyManager.ProxyEntry> list = ProxyManager.INSTANCE.getProxies();
                int idx = ProxyManager.INSTANCE.getActiveIndex();
                if (idx >= 0 && idx < list.size()) {
                    ProxyManager.ProxyEntry target = list.get(idx);
                    setStatus("Testing " + target.getHost() + "...", 0xFFE8D57C);
                    ProxyManager.INSTANCE.testProxyAsync(target).whenComplete((res, err) -> mc.addScheduledTask(() -> {
                        if (err != null) {
                            setStatus("Test error: " + err.getMessage(), 0xFFFF7070);
                        } else {
                            boolean ok = res.endsWith("OK");
                            setStatus(target.getHost() + " -> " + res, ok ? 0xFF7CE88C : 0xFFFF7070);
                        }
                    }));
                } else {
                    setStatus("Select a proxy first", 0xFFFF7070);
                }
                break;
            case 7:
                int rmIdx = ProxyManager.INSTANCE.getActiveIndex();
                if (rmIdx >= 0) {
                    ProxyManager.INSTANCE.removeProxy(rmIdx);
                    setStatus("Removed proxy", 0xFFCCCCCC);
                }
                break;
            case 8:
                ProxyManager.INSTANCE.clearAll();
                toggleBtn.displayString = getToggleLabel();
                setStatus("Cleared all proxies", 0xFFCCCCCC);
                break;
        }
    }

    private void setStatus(String text, int color) {
        this.statusText = text;
        this.statusColor = color;
    }

    @Override
    public void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        try {
            super.mouseClicked(mouseX, mouseY, mouseButton);
        } catch (Throwable t) {
            Demise.LOGGER.warn(t);
        }
        inputField.mouseClicked(mouseX, mouseY, mouseButton);

        int cardX = (width - CARD_W) / 2;
        int cardY = Math.max(10, (height - CARD_H) / 2);
        int innerX = cardX + 14;
        int innerW = CARD_W - 28;
        int listY = cardY + 68;

        List<ProxyManager.ProxyEntry> list = ProxyManager.INSTANCE.getProxies();
        int end = Math.min(list.size(), scrollOffset + VISIBLE_ROWS);
        for (int i = scrollOffset; i < end; i++) {
            int rowIdx = i - scrollOffset;
            int ry = listY + 4 + rowIdx * 21;
            if (MouseUtils.isHovered(innerX + 4, ry, innerW - 8, 19, mouseX, mouseY)) {
                ProxyManager.INSTANCE.setActiveIndex(i);
                ProxyManager.INSTANCE.setEnabled(true);
                ProxyManager.INSTANCE.save();
                toggleBtn.displayString = getToggleLabel();
                setStatus("", 0xFFBBBBBB);
                return;
            }
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(parent);
            return;
        }
        // intercept ctrl+v so multi-line proxy lists import cleanly instead of getting flattened into the text box
        if (isKeyComboCtrlV(keyCode)) {
            int count = ProxyManager.INSTANCE.importFromClipboard();
            if (count > 0) {
                inputField.setText("");
                setStatus("Imported " + count + " prox" + (count == 1 ? "y" : "ies") + " from clipboard", 0xFF7CE88C);
            } else {
                inputField.textboxKeyTyped(typedChar, keyCode);
            }
            return;
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            int addedFromBox = ProxyManager.INSTANCE.importFromText(inputField.getText());
            if (addedFromBox > 0) {
                inputField.setText("");
                setStatus("Added " + addedFromBox + " prox" + (addedFromBox == 1 ? "y" : "ies"), 0xFF7CE88C);
            } else {
                setStatus("Invalid format (use ip:port or ip:port:user:pass)", 0xFFFF7070);
            }
            return;
        }
        inputField.textboxKeyTyped(typedChar, keyCode);
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
    }
}

package wtf.demise.gui.click.components.cosmetics;

// contract for secondary pages rendered inside the cosmetics right-hand panel
public interface CosmeticPage {
    void drawPage(float x, float y, float w, float h, int mouseX, int mouseY);

    // returns true when the page requests returning to the cosmetics overview
    boolean mouseClicked(float x, float y, float w, float h, int mouseX, int mouseY, int mouseButton);

    void mouseReleased(int mouseX, int mouseY, int state);

    void keyTyped(char typedChar, int keyCode);
}

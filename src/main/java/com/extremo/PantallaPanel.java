package com.extremo;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class PantallaPanel extends Screen {
    private final Panel panel;

    public PantallaPanel(Panel panel) {
        super(Component.literal(panel.titulo()));
        this.panel = panel;
    }

    @Override
    protected void init() {
        String[] botones = panel.botones().split(";");
        for (int i = 0; i < botones.length; i++) {
            String[] partes = botones[i].split("\\|");
            addRenderableWidget(Button.builder(Component.literal(partes[0]), b -> {
                onClose();
                ClientPlayNetworking.send(new Accion(partes[1]));
            }).bounds(width / 2 - 100, height / 2 - 70 + i * 23, 200, 20).build());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int x = width / 2, y = height / 2;
        g.fill(x - 112, y - 100, x + 112, y + 100, 0xFFB8862B);
        g.fill(x - 110, y - 98, x + 110, y + 98, 0xFF17172A);
        super.extractRenderState(g);
        g.centeredText(font, title, x, y - 88, 0xFFFFC94A);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}

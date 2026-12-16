package com.extremo;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public class Cliente implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(Panel.TYPE, (panel, context) ->
                context.client().gui.setScreen(new PantallaPanel(panel)));
    }
}

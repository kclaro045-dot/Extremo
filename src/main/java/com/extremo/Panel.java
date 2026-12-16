package com.extremo;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record Panel(String titulo, String botones) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<Panel> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("extremo", "panel"));
    public static final StreamCodec<RegistryFriendlyByteBuf, Panel> CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, Panel::titulo, ByteBufCodecs.STRING_UTF8, Panel::botones, Panel::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}

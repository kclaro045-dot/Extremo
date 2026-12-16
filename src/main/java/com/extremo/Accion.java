package com.extremo;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record Accion(String texto) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<Accion> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("extremo", "accion"));
    public static final StreamCodec<RegistryFriendlyByteBuf, Accion> CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, Accion::texto, Accion::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}

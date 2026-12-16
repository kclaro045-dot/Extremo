package com.extremo;

import com.google.gson.Gson;
import com.mojang.serialization.Codec;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.CreativeModeTabs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class Extremo implements ModInitializer {
    static class Carta { String para, de, item; int cantidad; }
    static class Datos {
        String dimension; int x, y, z, vida;
        List<Carta> cartas = new ArrayList<>();
    }
    record Oferta(Item item, int cantidad, int precio) {}

    /** Precios de la tienda: objeto, cantidad, monedas. */
    static final List<Oferta> TIENDA = List.of(
            new Oferta(Items.BREAD, 8, 3), new Oferta(Items.COOKED_BEEF, 8, 6),
            new Oferta(Items.ARROW, 16, 4), new Oferta(Items.IRON_INGOT, 4, 8),
            new Oferta(Items.GOLDEN_APPLE, 1, 20), new Oferta(Items.DIAMOND, 1, 25));

    static final AttachmentType<String> ES_TIENDA = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("extremo", "tienda"), b -> b.persistent(Codec.STRING));
    static final AttachmentType<Integer> SALDO = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("extremo", "saldo"), b -> b.persistent(Codec.INT).copyOnDeath());

    static final Item NUCLEO = item("nucleo"), VENDEDOR = item("vendedor"),
            BANCO = item("banco"), CORREO = item("correo");

    private static ResourceKey<Item> clave(String nombre) {
        return ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("extremo", nombre));
    }

    private static Item item(String nombre) {
        ResourceKey<Item> k = clave(nombre);
        return Registry.register(BuiltInRegistries.ITEM, k, new Item(new Item.Properties().setId(k).stacksTo(1)));
    }

    private static boolean lleva(ServerPlayer p, Item item) {
        return p.getMainHandItem().is(item) || p.getOffhandItem().is(item);
    }

    private final Map<UUID, Long> ultimoGolpe = new HashMap<>();
    private final Gson gson = new Gson();
    private Datos datos = new Datos();

    private Path archivo() { return FabricLoader.getInstance().getConfigDir().resolve("extremo.json"); }

    private void guardar() {
        try { Files.writeString(archivo(), gson.toJson(datos)); }
        catch (IOException e) { System.err.println("No se pudo guardar extremo.json: " + e); }
    }

    private boolean esNucleo(Level level, BlockPos pos) {
        return datos.vida > 0 && pos.getX() == datos.x && pos.getY() == datos.y && pos.getZ() == datos.z
                && level.dimension().toString().equals(datos.dimension);
    }

    private static Item moneda() {
        return BuiltInRegistries.ITEM.getOptional(Identifier.fromNamespaceAndPath("moneda", "moneda"))
                .orElse(Items.GOLD_NUGGET);
    }

    private static int contar(ServerPlayer p, Item item) {
        int total = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(item)) total += inv.getItem(i).getCount();
        }
        return total;
    }

    private static void quitar(ServerPlayer p, Item item, int cantidad) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize() && cantidad > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(item)) {
                int n = Math.min(cantidad, s.getCount());
                s.shrink(n);
                cantidad -= n;
            }
        }
    }

    private static void dar(ServerPlayer p, Item item, int cantidad) {
        while (cantidad > 0) {
            ItemStack s = new ItemStack(item);
            int n = Math.min(cantidad, s.getMaxStackSize());
            s.setCount(n);
            Block.popResource(p.level(), p.blockPosition(), s);
            cantidad -= n;
        }
    }

    private static int decir(ServerPlayer p, String texto) {
        p.sendOverlayMessage(Component.literal(texto));
        return 1;
    }

    private static void panel(ServerPlayer p, String titulo, String botones) {
        ServerPlayNetworking.send(p, new Panel(titulo, botones));
    }

    private void banco(ServerPlayer p) {
        panel(p, "BANCO  •  Saldo: " + p.getAttachedOrElse(SALDO, 0),
                "Depositar 10|depositar 10;Depositar 64|depositar 64;"
                + "Retirar 10|retirar 10;Retirar 64|retirar 64");
    }

    private int mover(ServerPlayer p, int n, boolean depositar) {
        int saldo = p.getAttachedOrElse(SALDO, 0);
        if (depositar) {
            if (contar(p, moneda()) < n) return decir(p, "No tenés tantas monedas");
            quitar(p, moneda(), n);
            p.setAttached(SALDO, saldo + n);
        } else {
            if (saldo < n) return decir(p, "Saldo insuficiente");
            p.setAttached(SALDO, saldo - n);
            dar(p, moneda(), n);
        }
        banco(p);
        return 1;
    }

    private int comprar(ServerPlayer p, int n) {
        boolean cerca = !p.level().getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(6),
                m -> m.hasAttached(ES_TIENDA)).isEmpty();
        if (!cerca) return decir(p, "Acercate a un vendedor");
        Oferta o = TIENDA.get(n);
        if (contar(p, moneda()) < o.precio()) return decir(p, "No te alcanza");
        quitar(p, moneda(), o.precio());
        dar(p, o.item(), o.cantidad());
        return decir(p, "¡Compra hecha!");
    }

    private int enviar(ServerPlayer p, String para) {
        ItemStack mano = p.getMainHandItem().is(CORREO) ? p.getOffhandItem() : p.getMainHandItem();
        if (mano.isEmpty()) return decir(p, "Poné en la otra mano lo que querés enviar");
        if (!mano.getComponentsPatch().isEmpty()) return decir(p, "No se pueden enviar objetos encantados, usados o con nombre");
        Carta c = new Carta();
        c.para = para.toLowerCase();
        c.de = p.getName().getString();
        c.item = BuiltInRegistries.ITEM.getKey(mano.getItem()).toString();
        c.cantidad = mano.getCount();
        datos.cartas.add(c);
        mano.setCount(0);
        guardar();
        return decir(p, "Enviado a " + para);
    }

    private int recibir(ServerPlayer p) {
        String yo = p.getName().getString().toLowerCase();
        int total = 0;
        for (var it = datos.cartas.iterator(); it.hasNext(); ) {
            Carta c = it.next();
            if (!c.para.equals(yo)) continue;
            var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(c.item));
            if (item.isEmpty()) continue;
            dar(p, item.get(), c.cantidad);
            p.sendSystemMessage(Component.literal("Paquete de " + c.de));
            it.remove();
            total++;
        }
        guardar();
        return decir(p, total == 0 ? "No tenés correo" : "Recibiste " + total + " paquete(s)");
    }

    private void correo(ServerPlayer p) {
        StringBuilder b = new StringBuilder("Recibir paquetes|recibir");
        p.level().getServer().getPlayerList().getPlayers().stream()
                .filter(o -> o != p).limit(6)
                .forEach(o -> b.append(";Enviar a ").append(o.getName().getString())
                        .append("|enviar ").append(o.getName().getString()));
        panel(p, "CORREO", b.toString());
    }

    private void accion(ServerPlayer p, String texto) {
        String[] partes = texto.split(" ");
        String dato = partes.length > 1 ? partes[1] : "";
        switch (partes[0]) {
            case "comprar" -> comprar(p, Integer.parseInt(dato));
            case "depositar", "retirar" -> {
                int n = Integer.parseInt(dato);
                if (lleva(p, BANCO) && n > 0) mover(p, n, partes[0].equals("depositar"));
            }
            case "recibir" -> { if (lleva(p, CORREO)) recibir(p); }
            case "enviar" -> { if (lleva(p, CORREO)) enviar(p, dato); }
            default -> {}
        }
    }

    @Override
    public void onInitialize() {
        try {
            if (Files.exists(archivo())) datos = gson.fromJson(Files.readString(archivo()), Datos.class);
        } catch (IOException e) {
            System.err.println("No se pudo leer extremo.json: " + e);
        }
        PayloadTypeRegistry.clientboundPlay().register(Panel.TYPE, Panel.CODEC);

        PayloadTypeRegistry.serverboundPlay().register(Accion.TYPE, Accion.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Accion.TYPE, (datos, context) -> {
            try {
                accion(context.player(), datos.texto());
            } catch (NumberFormatException | IndexOutOfBoundsException e) {
                System.err.println("Acción inválida: " + datos.texto());
            }
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(salida -> {
            salida.accept(NUCLEO);
            salida.accept(VENDEDOR);
            salida.accept(BANCO);
            salida.accept(CORREO);
        });

        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide() || player.isSpectator()) return InteractionResult.PASS;
            ItemStack stack = player.getItemInHand(hand);
            if (stack.is(BANCO)) banco((ServerPlayer) player);
            else if (stack.is(CORREO)) correo((ServerPlayer) player);
            else return InteractionResult.PASS;
            return InteractionResult.SUCCESS;
        });

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            ItemStack stack = player.getItemInHand(hand);
            boolean nucleo = stack.is(NUCLEO);
            if (level.isClientSide() || player.isSpectator() || (!nucleo && !stack.is(VENDEDOR))) {
                return InteractionResult.PASS;
            }
            ServerPlayer p = (ServerPlayer) player;
            BlockPos pos = hit.getBlockPos().relative(hit.getDirection());
            if (nucleo) {
                if (datos.vida > 0) {
                    decir(p, "Ya hay un núcleo colocado");
                    return InteractionResult.SUCCESS;
                }
                if (!p.level().getBlockState(pos).isAir()) return InteractionResult.SUCCESS;
                p.level().setBlockAndUpdate(pos, Blocks.CRYING_OBSIDIAN.defaultBlockState());
                datos.dimension = p.level().dimension().toString();
                datos.x = pos.getX(); datos.y = pos.getY(); datos.z = pos.getZ();
                datos.vida = 500;
                guardar();
                decir(p, "Núcleo colocado: 500 de vida");
            } else {
                var tipo = BuiltInRegistries.ENTITY_TYPE
                        .getOptional(Identifier.fromNamespaceAndPath("minecraft", "villager")).orElseThrow();
                if (!(tipo.spawn(p.level(), pos, EntitySpawnReason.SPAWN_ITEM_USE) instanceof Mob mob)) {
                    return InteractionResult.SUCCESS;
                }
                mob.setAttached(ES_TIENDA, "si");
                mob.setNoAi(true);
                mob.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, -1, 4));
                mob.setPersistenceRequired();
                mob.setCustomName(Component.literal("Tienda"));
                mob.setCustomNameVisible(true);
            }
            if (!p.hasInfiniteMaterials()) stack.shrink(1);
            return InteractionResult.SUCCESS;
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND || !entity.hasAttached(ES_TIENDA)) {
                return InteractionResult.PASS;
            }
            if (player.isShiftKeyDown() && player.getMainHandItem().is(VENDEDOR)) {
                entity.discard();
                return InteractionResult.SUCCESS;
            }
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < TIENDA.size(); i++) {
                Oferta o = TIENDA.get(i);
                if (i > 0) b.append(';');
                b.append(o.cantidad()).append("x ")
                        .append(new ItemStack(o.item()).getHoverName().getString())
                        .append(" - ").append(o.precio()).append(" monedas|comprar ").append(i);
            }
            panel((ServerPlayer) player, "TIENDA", b.toString());
            return InteractionResult.SUCCESS;
        });

        AttackBlockCallback.EVENT.register((player, level, hand, pos, lado) -> {
            if (level.isClientSide() || player.isSpectator() || !esNucleo(level, pos)) return InteractionResult.PASS;
            long ahora = level.getGameTime();
            if (ahora - ultimoGolpe.getOrDefault(player.getUUID(), 0L) < 10) return InteractionResult.PASS;
            ultimoGolpe.put(player.getUUID(), ahora);
            datos.vida = Math.max(0, datos.vida - (int) Math.max(1, player.getAttributeValue(Attributes.ATTACK_DAMAGE)));
            var lista = ((ServerPlayer) player).level().getServer().getPlayerList();
            if (datos.vida == 0) {
                level.removeBlock(pos, false);
                lista.broadcastSystemMessage(Component.literal("¡El núcleo fue destruido!"), false);
            } else {
                lista.broadcastSystemMessage(Component.literal("Núcleo: " + datos.vida + "/500"), true);
            }
            guardar();
            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) -> !esNucleo(level, pos));
    }
}

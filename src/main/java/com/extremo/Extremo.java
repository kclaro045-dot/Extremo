package com.extremo;

import com.google.gson.Gson;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionLevel;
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
                "Depositar 10|banco depositar 10;Depositar 64|banco depositar 64;"
                + "Retirar 10|banco retirar 10;Retirar 64|banco retirar 64");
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
        ItemStack mano = p.getMainHandItem();
        if (mano.isEmpty()) return decir(p, "Tené en la mano lo que querés enviar");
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

    private static ServerPlayer yo(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        return c.getSource().getPlayerOrException();
    }


    @Override
    public void onInitialize() {
        try {
            if (Files.exists(archivo())) datos = gson.fromJson(Files.readString(archivo()), Datos.class);
        } catch (IOException e) {
            System.err.println("No se pudo leer extremo.json: " + e);
        }
        PayloadTypeRegistry.clientboundPlay().register(Panel.TYPE, Panel.CODEC);

        CommandRegistrationCallback.EVENT.register((d, acceso, entorno) -> {
            d.register(Commands.literal("nucleo").requires(Commands.hasPermission(new PermissionCheck.Require(new Permission.HasCommandLevel(PermissionLevel.byId(2))))).executes(c -> {
                ServerPlayer p = yo(c);
                BlockPos pos = p.blockPosition().relative(p.getDirection(), 2);
                p.level().setBlockAndUpdate(pos, Blocks.CRYING_OBSIDIAN.defaultBlockState());
                datos.dimension = p.level().dimension().toString();
                datos.x = pos.getX(); datos.y = pos.getY(); datos.z = pos.getZ();
                datos.vida = 500;
                guardar();
                return decir(p, "Núcleo colocado: 500 de vida");
            }));
            d.register(Commands.literal("vendedor").requires(Commands.hasPermission(new PermissionCheck.Require(new Permission.HasCommandLevel(PermissionLevel.byId(2))))).executes(c -> {
                ServerPlayer p = yo(c);
                var mobs = p.level().getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(4), m -> true);
                if (mobs.isEmpty()) return decir(p, "No hay ningún mob cerca");
                Mob mob = mobs.stream().min(Comparator.comparingDouble(m -> m.distanceToSqr(p))).get();
                mob.setAttached(ES_TIENDA, "si");
                mob.setNoAi(true);
                mob.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4));
                mob.setPersistenceRequired();
                mob.setCustomName(Component.literal("Tienda"));
                mob.setCustomNameVisible(true);
                return decir(p, "Vendedor creado");
            }));
            d.register(Commands.literal("comprar").then(
                    Commands.argument("n", IntegerArgument.integer(0, TIENDA.size() - 1))
                            .executes(c -> comprar(yo(c), IntegerArgument.getInteger(c, "n")))));
            d.register(Commands.literal("banco")
                    .executes(c -> { banco(yo(c)); return 1; })
                    .then(Commands.literal("depositar").then(Commands.argument("n", IntegerArgument.integer(1, 10000))
                            .executes(c -> mover(yo(c), IntegerArgument.getInteger(c, "n"), true))))
                    .then(Commands.literal("retirar").then(Commands.argument("n", IntegerArgument.integer(1, 10000))
                            .executes(c -> mover(yo(c), IntegerArgument.getInteger(c, "n"), false)))));
            d.register(Commands.literal("correo")
                    .executes(c -> {
                        ServerPlayer p = yo(c);
                        StringBuilder b = new StringBuilder("Recibir paquetes|correo recibir");
                        p.level().getServer().getPlayerList().getPlayers().stream()
                                .filter(o -> o != p).limit(6)
                                .forEach(o -> b.append(";Enviar a ").append(o.getName().getString())
                                        .append("|correo enviar ").append(o.getName().getString()));
                        panel(p, "CORREO", b.toString());
                        return 1;
                    })
                    .then(Commands.literal("recibir").executes(c -> recibir(yo(c))))
                    .then(Commands.literal("enviar").then(Commands.argument("jugador", StringArgument.word())
                            .executes(c -> enviar(yo(c), StringArgument.getString(c, "jugador"))))));
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND || !entity.hasAttached(ES_TIENDA)) {
                return InteractionResult.PASS;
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

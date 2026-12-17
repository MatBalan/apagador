package com.apagador;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.screen.slot.CraftingResultSlot;
import net.minecraft.screen.slot.Slot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.stat.Stats;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class Apagador implements ModInitializer {
    record Bloco(String dim, long pos, int estado) {}

    static class Missao {
        int tipo, meta, progresso;
        List<Bloco> blocos = new ArrayList<>();
    }

    private static final String[] NOMES = {"Mate monstros ou animais", "Pule", "Ande ou corra (blocos)"};
    private static final int[] METAS = {10, 100, 500};
    private static final Gson GSON = new Gson();
    private static Map<String, Missao> apagados = new LinkedHashMap<>();
    private static final Map<UUID, int[]> anterior = new HashMap<>();
    private static int ticks;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(Apagador::carregar);
        ServerLifecycleEvents.SERVER_STOPPING.register(Apagador::salvar);
        ServerTickEvents.END_SERVER_TICK.register(Apagador::tick);
        CommandRegistrationCallback.EVENT.register((d, access, env) -> d.register(
            CommandManager.literal("apagados").executes(ctx -> {
                if (apagados.isEmpty()) ctx.getSource().sendFeedback(() -> Text.literal("Nada foi apagado."), false);
                apagados.forEach((id, m) -> ctx.getSource().sendFeedback(() -> Text.empty()
                    .append(item(id).getName()).append(": " + NOMES[m.tipo] + " " + m.progresso + "/" + m.meta + " ou " + preco(id) + " esmeraldas (" + id + ")"), false));
                return 1;
            })));
        CommandRegistrationCallback.EVENT.register((d, access, env) -> d.register(
            CommandManager.literal("recuperar").then(
                CommandManager.argument("item", StringArgumentType.greedyString())
                    .suggests((ctx, b) -> {
                        apagados.keySet().forEach(b::suggest);
                        return b.buildFuture();
                    })
                    .executes(ctx -> comprar(ctx.getSource().getPlayerOrThrow(),
                        StringArgumentType.getString(ctx, "item"))))));
    }

    // Preço em esmeraldas: mude os valores aqui
    private static int preco(String id) {
        if (id.contains("netherite")) return 64;
        if (id.contains("diamond")) return 32;
        if (id.contains("iron") || id.contains("gold")) return 16;
        return 5;
    }

    private static int comprar(ServerPlayerEntity p, String id) {
        if (!id.contains(":")) id = "minecraft:" + id;
        Missao m = apagados.get(id);
        if (m == null) {
            p.sendMessage(Text.literal("§cEsse item não está apagado."), false);
            return 0;
        }
        var inv = p.getInventory();
        int falta = preco(id), total = 0;
        for (int i = 0; i < inv.size(); i++)
            if (inv.getStack(i).isOf(Items.EMERALD)) total += inv.getStack(i).getCount();
        if (total < falta) {
            p.sendMessage(Text.literal("§cVocê precisa de " + falta + " esmeraldas e tem " + total + "."), false);
            return 0;
        }
        for (int i = 0; i < inv.size() && falta > 0; i++) {
            ItemStack st = inv.getStack(i);
            if (!st.isOf(Items.EMERALD)) continue;
            int tirar = Math.min(falta, st.getCount());
            st.decrement(tirar);
            falta -= tirar;
        }
        m.progresso = m.meta; // recuperar() devolve no próximo tick
        return 1;
    }

    private static Item item(String id) {
        return Registries.ITEM.get(Identifier.of(id));
    }

    public static void apagar(ServerPlayerEntity p, Item it) {
        String id = Registries.ITEM.getId(it).toString();
        if (it == Items.EMERALD || apagados.containsKey(id)) return; // a moeda nunca some
        Missao m = new Missao();
        m.tipo = p.getRandom().nextInt(NOMES.length);
        m.meta = METAS[m.tipo];
        apagados.put(id, m);
        p.sendMessage(Text.literal("§cApagado do mundo: ").append(it.getName())
            .append("§e | Para recuperar: " + NOMES[m.tipo] + " x" + m.meta + " ou /recuperar " + id + " (" + preco(id) + " esmeraldas)"), false);
    }

    private static int[] estatisticas(ServerPlayerEntity p) {
        var s = p.getStatHandler();
        return new int[] {
            s.getStat(Stats.CUSTOM.getOrCreateStat(Stats.MOB_KILLS)),
            s.getStat(Stats.CUSTOM.getOrCreateStat(Stats.JUMP)),
            s.getStat(Stats.CUSTOM.getOrCreateStat(Stats.WALK_ONE_CM))
                + s.getStat(Stats.CUSTOM.getOrCreateStat(Stats.SPRINT_ONE_CM))
        };
    }

    private static boolean sumido(ItemStack s) {
        return !s.isEmpty() && apagados.containsKey(Registries.ITEM.getId(s.getItem()).toString());
    }

    private static void tick(MinecraftServer server) {
        ticks++;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            int[] agora = estatisticas(p);
            int[] antes = anterior.put(p.getUuid(), agora);
            if (antes != null) {
                for (Missao m : apagados.values()) {
                    int delta = agora[m.tipo] - antes[m.tipo];
                    // distância vem em centímetros
                    if (m.tipo == 2) delta = agora[2] / 100 - antes[2] / 100;
                    m.progresso += delta;
                }
            }

            var inv = p.getInventory();
            for (int i = 0; i < inv.size(); i++)
                if (sumido(inv.getStack(i))) inv.setStack(i, ItemStack.EMPTY);
            var tela = p.currentScreenHandler;
            if (sumido(tela.getCursorStack())) tela.setCursorStack(ItemStack.EMPTY);
            for (Slot slot : tela.slots)
                if (!(slot instanceof CraftingResultSlot) && sumido(slot.getStack())) slot.setStack(ItemStack.EMPTY);

            if (ticks % 20 == 0) limparArea(p);
        }
        recuperar(server);
        if (ticks % 1200 == 0) salvar(server);
    }

    private static void limparArea(ServerPlayerEntity p) {
        if (apagados.isEmpty()) return;
        ServerWorld w = p.getEntityWorld();
        for (ItemEntity e : w.getEntitiesByType(EntityType.ITEM, e -> sumido(e.getStack()))) e.discard();

        String dim = w.getRegistryKey().getValue().toString();
        BlockPos c = p.getBlockPos();
        for (BlockPos pos : BlockPos.iterate(c.add(-16, -12, -16), c.add(16, 12, 16))) {
            BlockState st = w.getBlockState(pos);
            if (st.isAir() || st.hasBlockEntity()) continue; // poupa baús e afins
            Missao m = apagados.get(Registries.ITEM.getId(st.getBlock().asItem()).toString());
            if (m == null) continue;
            m.blocos.add(new Bloco(dim, pos.asLong(), Block.getRawIdFromState(st)));
            w.setBlockState(pos, net.minecraft.block.Blocks.AIR.getDefaultState(),
                Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
        }
    }

    private static void recuperar(MinecraftServer server) {
        var it = apagados.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            Missao m = e.getValue();
            if (m.progresso < m.meta) continue;
            for (Bloco b : m.blocos) {
                ServerWorld w = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(b.dim())));
                BlockPos pos = BlockPos.fromLong(b.pos());
                if (w != null && w.getBlockState(pos).isAir())
                    w.setBlockState(pos, Block.getStateFromRawId(b.estado()), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
            }
            it.remove();
            server.getPlayerManager().broadcast(
                Text.literal("§aRecuperado: ").append(item(e.getKey()).getName()), false);
        }
    }

    private static Path arquivo(MinecraftServer s) {
        return s.getSavePath(WorldSavePath.ROOT).resolve("apagador.json");
    }

    private static void carregar(MinecraftServer s) {
        apagados = new LinkedHashMap<>();
        anterior.clear();
        try {
            if (Files.exists(arquivo(s)))
                apagados = GSON.fromJson(Files.readString(arquivo(s)),
                    new TypeToken<LinkedHashMap<String, Missao>>() {}.getType());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static void salvar(MinecraftServer s) {
        try {
            Files.writeString(arquivo(s), GSON.toJson(apagados));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}

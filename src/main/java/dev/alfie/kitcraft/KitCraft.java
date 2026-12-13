package dev.alfie.kitcraft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public class KitCraft implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("KitCraft");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, JsonObject> KITS = new LinkedHashMap<>();
    private static final EquipmentSlot[] ARMOUR_SLOTS = {
        EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };
    private static Path dataFile;

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(Commands.literal("kits")
                .executes(ctx -> listKits(ctx.getSource().getPlayerOrException()))
                .then(Commands.literal("create").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> createKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("delete").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> deleteKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("equip")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> equipKit(ctx.getSource().getPlayerOrException(),
                            StringArgumentType.getString(ctx, "name")))))));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(this::load);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(this::save);
    }

    private void load(MinecraftServer server) {
        dataFile = server.getWorldPath(LevelResource.ROOT).resolve("data/kitcraft/kits.json");
        KITS.clear();
        if (!Files.exists(dataFile)) return;
        try {
            JsonObject root = GSON.fromJson(Files.readString(dataFile), JsonObject.class);
            if (root != null) for (var entry : root.entrySet()) KITS.put(entry.getKey(), entry.getValue().getAsJsonObject());
        } catch (Exception e) {
            LOGGER.error("KitCraft could not load kits", e);
        }
    }

    private void save(MinecraftServer server) {
        if (dataFile == null) return;
        try {
            Files.createDirectories(dataFile.getParent());
            JsonObject root = new JsonObject();
            KITS.forEach(root::add);
            Files.writeString(dataFile, GSON.toJson(root));
        } catch (IOException e) {
            LOGGER.error("KitCraft could not save kits", e);
        }
    }

    private int listKits(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("Available kits:")
            .withStyle(s -> s.withColor(TextColor.fromRgb(0x55FFFF))));
        if (KITS.isEmpty()) {
            player.sendSystemMessage(Component.literal("No kits have been created yet."));
            return Command.SINGLE_SUCCESS;
        }
        KITS.keySet().forEach(name -> player.sendSystemMessage(
            Component.literal("• " + name + "  [EQUIP]")
                .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55))
                    .withClickEvent(new ClickEvent.RunCommand("/kits equip " + name))
                    .withUnderlined(true))));
        return Command.SINGLE_SUCCESS;
    }

    private JsonObject encodeKit(ServerPlayer player) {
        Inventory inv = player.getInventory();
        JsonObject kit = new JsonObject();
        JsonArray items = new JsonArray();
        for (int i = 0; i < 36; i++) {
            items.add(ItemStack.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, inv.getItem(i)).getOrThrow());
        }
        kit.add("inventory", items);

        JsonArray armour = new JsonArray();
        for (EquipmentSlot slot : ARMOUR_SLOTS) {
            armour.add(ItemStack.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE,
                player.getItemBySlot(slot)).getOrThrow());
        }
        kit.add("armour", armour);
        kit.add("offhand", ItemStack.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE,
            player.getItemBySlot(EquipmentSlot.OFFHAND)).getOrThrow());
        return kit;
    }

    private int createKit(ServerPlayer player, MinecraftServer server, String name) {
        KITS.put(name.toLowerCase(), encodeKit(player));
        save(server);
        player.sendSystemMessage(Component.literal("Saved kit '" + name + "'."));
        return Command.SINGLE_SUCCESS;
    }

    private int deleteKit(ServerPlayer player, MinecraftServer server, String name) {
        if (KITS.remove(name.toLowerCase()) == null) {
            player.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }
        save(server);
        player.sendSystemMessage(Component.literal("Deleted kit '" + name + "'."));
        return Command.SINGLE_SUCCESS;
    }

    private int equipKit(ServerPlayer player, String name) {
        JsonObject kit = KITS.get(name.toLowerCase());
        if (kit == null) {
            player.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }

        Inventory inv = player.getInventory();
        inv.clearContent();
        JsonArray items = kit.getAsJsonArray("inventory");
        for (int i = 0; i < Math.min(36, items.size()); i++) {
            inv.setItem(i, ItemStack.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, items.get(i)).getOrThrow());
        }

        JsonArray armour = kit.getAsJsonArray("armour");
        for (int i = 0; i < Math.min(ARMOUR_SLOTS.length, armour.size()); i++) {
            player.setItemSlot(ARMOUR_SLOTS[i],
                ItemStack.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, armour.get(i)).getOrThrow());
        }
        player.setItemSlot(EquipmentSlot.OFFHAND,
            ItemStack.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, kit.get("offhand")).getOrThrow());
        inv.setChanged();
        player.sendSystemMessage(Component.literal("Equipped kit '" + name + "'."));
        return Command.SINGLE_SUCCESS;
    }
}

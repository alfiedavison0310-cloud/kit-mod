package dev.alfie.kitcraft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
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
import java.util.Locale;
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
                .then(Commands.literal("create")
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
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))));
        ServerLifecycleEvents.SERVER_STARTED.register(this::load);
        ServerLifecycleEvents.SERVER_STOPPING.register(this::save);
    }

    private void load(MinecraftServer server) {
        dataFile = server.getWorldPath(LevelResource.ROOT).resolve("data/kitcraft/kits.json");
        KITS.clear();
        if (!Files.exists(dataFile)) return;
        try {
            JsonObject root = GSON.fromJson(Files.readString(dataFile), JsonObject.class);
            if (root != null) {
                for (var entry : root.entrySet()) {
                    if (entry.getValue().isJsonObject()) KITS.put(entry.getKey(), entry.getValue().getAsJsonObject());
                }
            }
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

    private DynamicOps<com.google.gson.JsonElement> ops(MinecraftServer server) {
        return RegistryOps.create(JsonOps.INSTANCE, server.registryAccess());
    }

    private int listKits(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("Available kits:"));
        if (KITS.isEmpty()) {
            player.sendSystemMessage(Component.literal("No kits have been created yet."));
            return Command.SINGLE_SUCCESS;
        }
        KITS.keySet().forEach(name -> player.sendSystemMessage(
            Component.literal("• " + name + " — equip with /kits equip " + name)));
        return Command.SINGLE_SUCCESS;
    }

    private JsonObject encodeKit(ServerPlayer player, MinecraftServer server) {
        Inventory inv = player.getInventory();
        DynamicOps<com.google.gson.JsonElement> ops = ops(server);
        JsonObject kit = new JsonObject();
        JsonArray items = new JsonArray();
        for (int i = 0; i < 36; i++) {
            items.add(ItemStack.CODEC.encodeStart(ops, inv.getItem(i)).getOrThrow());
        }
        kit.add("inventory", items);

        JsonArray armour = new JsonArray();
        for (EquipmentSlot slot : ARMOUR_SLOTS) {
            armour.add(ItemStack.CODEC.encodeStart(ops, player.getItemBySlot(slot)).getOrThrow());
        }
        kit.add("armour", armour);
        kit.add("offhand", ItemStack.CODEC.encodeStart(ops,
            player.getItemBySlot(EquipmentSlot.OFFHAND)).getOrThrow());
        return kit;
    }

    private int createKit(ServerPlayer player, MinecraftServer server, String name) {
        try {
            KITS.put(name.toLowerCase(Locale.ROOT), encodeKit(player, server));
            save(server);
            player.sendSystemMessage(Component.literal("Saved kit '" + name + "'."));
            return Command.SINGLE_SUCCESS;
        } catch (Exception e) {
            LOGGER.error("Could not create kit '{}'", name, e);
            player.sendSystemMessage(Component.literal("Could not save that kit. Check the server log for the KitCraft error."));
            return 0;
        }
    }

    private int deleteKit(ServerPlayer player, MinecraftServer server, String name) {
        if (KITS.remove(name.toLowerCase(Locale.ROOT)) == null) {
            player.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }
        save(server);
        player.sendSystemMessage(Component.literal("Deleted kit '" + name + "'."));
        return Command.SINGLE_SUCCESS;
    }

    private int equipKit(ServerPlayer player, MinecraftServer server, String name) {
        JsonObject kit = KITS.get(name.toLowerCase(Locale.ROOT));
        if (kit == null) {
            player.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }

        try {
            DynamicOps<com.google.gson.JsonElement> ops = ops(server);
            Inventory inv = player.getInventory();
            JsonArray items = kit.getAsJsonArray("inventory");
            JsonArray armour = kit.getAsJsonArray("armour");

            ItemStack[] decodedItems = new ItemStack[36];
            for (int i = 0; i < Math.min(36, items.size()); i++) {
                decodedItems[i] = ItemStack.CODEC.parse(ops, items.get(i)).getOrThrow();
            }
            ItemStack[] decodedArmour = new ItemStack[ARMOUR_SLOTS.length];
            for (int i = 0; i < Math.min(ARMOUR_SLOTS.length, armour.size()); i++) {
                decodedArmour[i] = ItemStack.CODEC.parse(ops, armour.get(i)).getOrThrow();
            }
            ItemStack offhand = ItemStack.CODEC.parse(ops, kit.get("offhand")).getOrThrow();

            inv.clearContent();
            for (int i = 0; i < decodedItems.length; i++) {
                if (decodedItems[i] != null) inv.setItem(i, decodedItems[i]);
            }
            for (int i = 0; i < decodedArmour.length; i++) {
                if (decodedArmour[i] != null) player.setItemSlot(ARMOUR_SLOTS[i], decodedArmour[i]);
            }
            player.setItemSlot(EquipmentSlot.OFFHAND, offhand);
            inv.setChanged();
            player.sendSystemMessage(Component.literal("Equipped kit '" + name + "'."));
            return Command.SINGLE_SUCCESS;
        } catch (Exception e) {
            LOGGER.error("Could not equip kit '{}'", name, e);
            player.sendSystemMessage(Component.literal("Could not equip that kit. Check the server log for the KitCraft error."));
            return 0;
        }
    }
}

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
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
                .executes(ctx -> openKitsMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer()))
                .then(Commands.literal("create")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> openCreateMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                            StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("delete").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> deleteKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("equip")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> equipKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("random")
                    .executes(ctx -> equipRandomKit(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer())))
                .then(Commands.literal("all").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> equipKitToEveryone(ctx.getSource().getPlayerOrException(),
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

    private ItemStack named(ItemStack stack, String name) {
        ItemStack copy = stack.copy();
        copy.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return copy;
    }

    private int openKitsMenu(ServerPlayer player, MinecraftServer server) {
        return openKitsMenu(player, server, 0);
    }

    private int openKitsMenu(ServerPlayer player, MinecraftServer server, int requestedPage) {
        // A six-row chest is Minecraft's largest standard chest menu.
        // The four middle rows hold 36 kits; the top and bottom rows are navigation.
        final int menuSize = 54;
        final int firstKitSlot = 9;
        final int kitSlotCount = 36;
        List<String> allNames = new ArrayList<>(KITS.keySet());
        int pageCount = Math.max(1, (allNames.size() + kitSlotCount - 1) / kitSlotCount);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        int fromIndex = page * kitSlotCount;
        List<String> names = new ArrayList<>(
            allNames.subList(fromIndex, Math.min(fromIndex + kitSlotCount, allNames.size()))
        );

        SimpleContainer display = new SimpleContainer(menuSize) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) { return false; }
            @Override public boolean canTakeItem(Container container, int slot, ItemStack stack) { return false; }
        };

        ItemStack trim = named(Items.GRAY_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        for (int i = 0; i < menuSize; i++) display.setItem(i, trim.copy());

        // Header
        display.setItem(0, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(1, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(2, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(3, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(4, named(Items.NETHER_STAR.getDefaultInstance(), "KITCRAFT"));
        display.setItem(5, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(6, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(7, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(8, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));

        for (int i = 0; i < names.size(); i++) {
            String kitName = names.get(i);
            JsonObject kitData = KITS.get(kitName);
            ItemStack icon = Items.CHEST.getDefaultInstance();
            try {
                if (kitData != null && kitData.has("logo")) {
                    icon = ItemStack.CODEC.parse(ops(server), kitData.get("logo")).getOrThrow();
                }
            } catch (Exception e) {
                LOGGER.warn("Could not load logo for kit '{}'", kitName, e);
            }
            display.setItem(firstKitSlot + i,
                named(icon, kitName + "  •  Click to equip"));
        }

        if (allNames.isEmpty()) {
            display.setItem(22, named(Items.BARRIER.getDefaultInstance(), "No kits created yet"));
        }

        // Footer controls
        display.setItem(45, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(46, named(Items.PAPER.getDefaultInstance(), "Use /kits create <name> to create a kit"));
        display.setItem(47, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(48, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(49, named(Items.MAP.getDefaultInstance(),
            "Page " + (page + 1) + " of " + pageCount + "  •  " + allNames.size() + " kits"));
        display.setItem(50, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(51, named(Items.CLOCK.getDefaultInstance(), "Random kit"));
        display.setItem(52, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(53, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));

        if (page > 0) {
            display.setItem(45, named(Items.ARROW.getDefaultInstance(), "Previous page"));
        }
        if (page + 1 < pageCount) {
            display.setItem(53, named(Items.ARROW.getDefaultInstance(), "Next page"));
        }

        player.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
            new ChestMenu(MenuType.GENERIC_9x6, id, inventory, display, 6) {
                @Override public void clicked(int slotId, int button, ClickType clickType, Player clickedPlayer) {
                    if (slotId >= 0 && slotId < menuSize) {
                        if (slotId == 45 && page > 0) {
                            openKitsMenu(player, server, page - 1);
                            return;
                        }
                        if (slotId == 53 && page + 1 < pageCount) {
                            openKitsMenu(player, server, page + 1);
                            return;
                        }
                        if (slotId == 51 && !KITS.isEmpty()) {
                            equipRandomKit(player, server);
                            player.closeContainer();
                            return;
                        }
                        int kitIndex = slotId - firstKitSlot;
                        if (kitIndex >= 0 && kitIndex < names.size()) {
                            equipKit(player, server, names.get(kitIndex));
                            player.closeContainer();
                        }
                        return;
                    }
                    super.clicked(slotId, button, clickType, clickedPlayer);
                }
            }, Component.literal("KitCraft — Kits • Page " + (page + 1))));
        return Command.SINGLE_SUCCESS;
    }

    private int openCreateMenu(ServerPlayer player, MinecraftServer server, String name) {
        SimpleContainer display = new SimpleContainer(27) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) { return slot == 13; }
            @Override public boolean canTakeItem(Container container, int slot, ItemStack stack) { return slot == 13; }
        };
        for (int i = 0; i < 27; i++) {
            display.setItem(i, named(Items.GRAY_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        }
        display.setItem(13, ItemStack.EMPTY);
        display.setItem(22, named(Items.LIME_DYE.getDefaultInstance(), "SAVE KIT"));
        display.setItem(4, named(Items.NAME_TAG.getDefaultInstance(), "Kit: " + name));
        player.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
            new ChestMenu(MenuType.GENERIC_9x3, id, inventory, display, 3) {
                @Override public void clicked(int slotId, int button, ClickType clickType, Player clickedPlayer) {
                    if (slotId == 13) {
                        super.clicked(slotId, button, clickType, clickedPlayer);
                        return;
                    }
                    if (slotId == 22 && clickedPlayer instanceof ServerPlayer serverPlayer) {
                        ItemStack logo = display.getItem(13);
                        if (logo.isEmpty()) {
                            serverPlayer.sendSystemMessage(Component.literal("Put an item in the logo slot first."));
                            return;
                        }
                        try {
                            // Return the selected logo to the player's inventory before snapshotting it,
                            // so choosing a logo does not consume the item or remove it from the saved kit.
                            serverPlayer.getInventory().add(logo.copy());
                            KITS.put(name.toLowerCase(Locale.ROOT), encodeKit(serverPlayer, server, logo));
                            save(server);
                            display.removeItemNoUpdate(13);
                            serverPlayer.sendSystemMessage(Component.literal("Saved kit '" + name + "'."));
                            serverPlayer.closeContainer();
                        } catch (Exception e) {
                            LOGGER.error("Could not create kit '{}'", name, e);
                            serverPlayer.sendSystemMessage(Component.literal("Could not save that kit. Check the server log."));
                        }
                        return;
                    }
                    if (slotId >= 0 && slotId < 27) return;
                    super.clicked(slotId, button, clickType, clickedPlayer);
                }
            }, Component.literal("Create Kit — " + name)));
        return Command.SINGLE_SUCCESS;
    }

    private JsonObject encodeKit(ServerPlayer player, MinecraftServer server, ItemStack logo) {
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
        kit.add("offhand", ItemStack.CODEC.encodeStart(ops, player.getItemBySlot(EquipmentSlot.OFFHAND)).getOrThrow());
        kit.add("logo", ItemStack.CODEC.encodeStart(ops, logo.copy()).getOrThrow());
        return kit;
    }

    private int equipRandomKit(ServerPlayer player, MinecraftServer server) {
        if (KITS.isEmpty()) {
            player.sendSystemMessage(Component.literal("There are no kits to choose from yet."));
            return 0;
        }
        List<String> names = new ArrayList<>(KITS.keySet());
        String selected = names.get(server.overworld().random.nextInt(names.size()));
        player.sendSystemMessage(Component.literal("Randomly selected kit: " + selected));
        return equipKit(player, server, selected);
    }

    private int equipKitToEveryone(ServerPlayer actor, MinecraftServer server, String name) {
        if (!KITS.containsKey(name.toLowerCase(Locale.ROOT))) {
            actor.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }
        List<ServerPlayer> onlinePlayers = server.getPlayerList().getPlayers();
        for (ServerPlayer target : onlinePlayers) {
            equipKit(target, server, name);
        }
        server.getPlayerList().broadcastSystemMessage(
            Component.literal(actor.getGameProfile().name() + " equipped kit '" + name + "' to everyone online."),
            false
        );
        return Command.SINGLE_SUCCESS;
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
            for (int i = 0; i < decodedItems.length; i++) if (decodedItems[i] != null) inv.setItem(i, decodedItems[i]);
            for (int i = 0; i < decodedArmour.length; i++) if (decodedArmour[i] != null) player.setItemSlot(ARMOUR_SLOTS[i], decodedArmour[i]);
            player.setItemSlot(EquipmentSlot.OFFHAND, offhand);
            inv.setChanged();
            player.sendSystemMessage(Component.literal("Equipped kit '" + name + "'."));
            return Command.SINGLE_SUCCESS;
        } catch (Exception e) {
            LOGGER.error("Could not equip kit '{}'", name, e);
            player.sendSystemMessage(Component.literal("Could not equip that kit. Check the server log."));
            return 0;
        }
    }
}

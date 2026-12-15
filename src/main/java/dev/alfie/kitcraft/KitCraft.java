package dev.alfie.kitcraft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.Map;

public class KitCraft implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("KitCraft");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, JsonObject> KITS = new LinkedHashMap<>();
    private static final List<String> KIT_CATEGORIES = List.of("All", "PvP", "Ranged", "Tank", "Special", "Custom");
    private static final EquipmentSlot[] ARMOUR_SLOTS = {
        EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };
    private static Path dataFile;
    private static Path favouritesFile;
    private static Path statsFile;
    private static Path settingsFile;
    private static int secretChance = 20;
    private static final Map<String, Long> KIT_EQUIP_COUNTS = new HashMap<>();
    private static final Map<UUID, Set<String>> FAVOURITES = new HashMap<>();

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(Commands.literal("kits")
                .executes(ctx -> openKitsMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer()))
                .then(Commands.literal("create")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> openCreateMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                            StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("hidden").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .executes(ctx -> openHiddenKitsMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer()))
                    .then(Commands.literal("create")
                        .then(Commands.argument("name", StringArgumentType.word())
                            .executes(ctx -> openCreateMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                                StringArgumentType.getString(ctx, "name"), true)))))
                .then(Commands.literal("delete").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> deleteKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("equip")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> equipKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("category").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("category", StringArgumentType.word())
                            .executes(ctx -> setKitCategory(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                                StringArgumentType.getString(ctx, "name"), StringArgumentType.getString(ctx, "category"))))))
                 .then(Commands.literal("secretchance").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("percent", IntegerArgumentType.integer(0, 100))
                        .executes(ctx -> setSecretChance(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), IntegerArgumentType.getInteger(ctx, "percent")))))
                .then(Commands.literal("stats")
                    .executes(ctx -> showStats(ctx.getSource().getPlayerOrException(), null))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> showStats(ctx.getSource().getPlayerOrException(),
                            StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("random")
                    .executes(ctx -> equipRandomKit(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer())))
                .then(Commands.literal("all").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> equipKitToEveryone(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))));
        ServerLifecycleEvents.SERVER_STARTED.register(this::load);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { save(server); saveFavourites(); saveStats(); });
    }

    private void load(MinecraftServer server) {
        dataFile = server.getWorldPath(LevelResource.ROOT).resolve("data/kitcraft/kits.json");
        KITS.clear();
        favouritesFile = dataFile.getParent().resolve("favourites.json");
        statsFile = dataFile.getParent().resolve("stats.json");
        settingsFile = dataFile.getParent().resolve("settings.json");
        secretChance = 20;
        if (Files.exists(settingsFile)) {
            try {
                JsonObject settings = GSON.fromJson(Files.readString(settingsFile), JsonObject.class);
                if (settings != null && settings.has("secretChance"))
                    secretChance = Math.max(0, Math.min(100, settings.get("secretChance").getAsInt()));
            } catch (Exception e) {
                LOGGER.error("KitCraft could not load settings", e);
            }
        }
        if (Files.exists(dataFile)) {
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
        KIT_EQUIP_COUNTS.clear();
        if (Files.exists(statsFile)) {
            try {
                JsonObject root = GSON.fromJson(Files.readString(statsFile), JsonObject.class);
                if (root != null) {
                    for (var entry : root.entrySet()) {
                        if (entry.getValue().isJsonPrimitive()) KIT_EQUIP_COUNTS.put(entry.getKey(), Math.max(0L, entry.getValue().getAsLong()));
                    }
                }
            } catch (Exception e) {
                LOGGER.error("KitCraft could not load kit statistics", e);
            }
        }
        FAVOURITES.clear();
        if (Files.exists(favouritesFile)) {
            try {
                JsonObject root = GSON.fromJson(Files.readString(favouritesFile), JsonObject.class);
                if (root != null) {
                    for (var entry : root.entrySet()) {
                        Set<String> names = new HashSet<>();
                        if (entry.getValue().isJsonArray()) {
                            for (var value : entry.getValue().getAsJsonArray()) {
                                if (value.isJsonPrimitive()) names.add(value.getAsString());
                            }
                        }
                        FAVOURITES.put(UUID.fromString(entry.getKey()), names);
                    }
                }
            } catch (Exception e) {
                LOGGER.error("KitCraft could not load favourites", e);
            }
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

    private void saveFavourites() {
        if (favouritesFile == null) return;
        try {
            Files.createDirectories(favouritesFile.getParent());
            JsonObject root = new JsonObject();
            FAVOURITES.forEach((uuid, names) -> {
                JsonArray array = new JsonArray();
                names.forEach(array::add);
                root.add(uuid.toString(), array);
            });
            Files.writeString(favouritesFile, GSON.toJson(root));
        } catch (IOException e) {
            LOGGER.error("KitCraft could not save favourites", e);
        }
    }

    private Set<String> favourites(ServerPlayer player) {
        return FAVOURITES.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>());
    }

    private void saveStats() {
        if (statsFile == null) return;
        try {
            Files.createDirectories(statsFile.getParent());
            JsonObject root = new JsonObject();
            KIT_EQUIP_COUNTS.forEach(root::addProperty);
            Files.writeString(statsFile, GSON.toJson(root));
        } catch (IOException e) {
            LOGGER.error("KitCraft could not save kit statistics", e);
        }
    }

    private int setSecretChance(ServerPlayer player, MinecraftServer server, int percent) {
        secretChance = percent;
        if (settingsFile != null) {
            try {
                Files.createDirectories(settingsFile.getParent());
                JsonObject settings = new JsonObject();
                settings.addProperty("secretChance", secretChance);
                Files.writeString(settingsFile, GSON.toJson(settings));
            } catch (IOException e) {
                LOGGER.error("KitCraft could not save settings", e);
                player.sendSystemMessage(Component.literal("Could not save settings. Check the server log."));
                return 0;
            }
        }
        player.sendSystemMessage(Component.literal("Secret kit chance set to " + secretChance + "%."));
        return Command.SINGLE_SUCCESS;
    }

    private int showStats(ServerPlayer player, String requestedName) {
        if (requestedName != null) {
            String key = requestedName.toLowerCase(Locale.ROOT);
            long count = KIT_EQUIP_COUNTS.getOrDefault(key, 0L);
            player.sendSystemMessage(Component.literal("Kit statistics — " + requestedName + ": " + count + " equips."));
            return Command.SINGLE_SUCCESS;
        }
        player.sendSystemMessage(Component.literal("§6KitCraft statistics — most equipped kits"));
        List<Map.Entry<String, Long>> ranking = new ArrayList<>(KIT_EQUIP_COUNTS.entrySet());
        ranking.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        if (ranking.isEmpty()) {
            player.sendSystemMessage(Component.literal("No kit statistics recorded yet."));
        } else {
            for (int i = 0; i < Math.min(10, ranking.size()); i++) {
                var entry = ranking.get(i);
                player.sendSystemMessage(Component.literal((i + 1) + ". " + entry.getKey() + " — " + entry.getValue() + " equips"));
            }
        }
        return Command.SINGLE_SUCCESS;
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
        return openKitsMenu(player, server, 0, false);
    }

    private int openKitsMenu(ServerPlayer player, MinecraftServer server, int requestedPage) {
        return openKitsMenu(player, server, requestedPage, false);
    }

    private int openKitsMenu(ServerPlayer player, MinecraftServer server, int requestedPage, boolean favouritesOnly) {
        return openKitsMenu(player, server, requestedPage, favouritesOnly, "All");
    }

    private int openKitsMenu(ServerPlayer player, MinecraftServer server, int requestedPage, boolean favouritesOnly, String categoryFilter) {
        return openKitsMenu(player, server, requestedPage, favouritesOnly, categoryFilter, false);
    }

    private int openHiddenKitsMenu(ServerPlayer player, MinecraftServer server) {
        return openKitsMenu(player, server, 0, false, "All", true);
    }

    private int openKitsMenu(ServerPlayer player, MinecraftServer server, int requestedPage, boolean favouritesOnly, String categoryFilter, boolean hiddenOnly) {
        // A six-row chest is Minecraft's largest standard chest menu.
        // The four middle rows hold 36 kits; the top and bottom rows are navigation.
        final int menuSize = 54;
        final int firstKitSlot = 9;
        final int kitSlotCount = 36;
        List<String> allNames = new ArrayList<>(KITS.keySet());
        allNames.removeIf(name -> isHidden(KITS.get(name)) != hiddenOnly);
        if (favouritesOnly) allNames.removeIf(name -> !favourites(player).contains(name));
        if (!"All".equals(categoryFilter)) allNames.removeIf(name -> !categoryOf(KITS.get(name)).equals(categoryFilter));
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

        ItemStack trim = named(Items.BLACK_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        ItemStack accent = named((hiddenOnly ? Items.PURPLE_STAINED_GLASS_PANE : Items.CYAN_STAINED_GLASS_PANE).getDefaultInstance(), " ");
        for (int i = 0; i < menuSize; i++) display.setItem(i, trim.copy());

        // Branded header with a distinct accent for the hidden-kit collection.
        for (int i = 0; i < 9; i++) display.setItem(i, accent.copy());
        display.setItem(1, named(Items.AMETHYST_SHARD.getDefaultInstance(), hiddenOnly ? "SECRET COLLECTION" : "KIT LIBRARY"));
        display.setItem(3, named(Items.DIAMOND.getDefaultInstance(), "KITCRAFT"));
        display.setItem(4, named(Items.NETHER_STAR.getDefaultInstance(), hiddenOnly ? "✦ HIDDEN KITS ✦" : "✦ CHOOSE YOUR KIT ✦"));
        display.setItem(5, named(Items.EMERALD.getDefaultInstance(), names.size() + " kits on this page"));
        display.setItem(7, named(Items.AMETHYST_SHARD.getDefaultInstance(), "Click a kit to equip"));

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
            boolean favourite = favourites(player).contains(kitName);
            String kitCategory = categoryOf(kitData);
            display.setItem(firstKitSlot + i,
                named(icon, (favourite ? "★ " : "☆ ") + kitName
                    + "  •  " + kitCategory + "  •  Click to equip  •  Shift-click to favourite"));
        }

        if (allNames.isEmpty()) {
            display.setItem(22, named(Items.BARRIER.getDefaultInstance(),
                favouritesOnly ? "No favourite kits yet" : (hiddenOnly ? "No hidden kits created yet" : "No kits created yet")));
        }

        // Footer controls: clear icons and concise descriptions.
        for (int i = 45; i < 54; i++) display.setItem(i, accent.copy());
        display.setItem(45, named(Items.ARROW.getDefaultInstance(), "Previous page"));
        display.setItem(46, named(Items.WRITABLE_BOOK.getDefaultInstance(),
            hiddenOnly ? "Create a hidden kit with /kits hidden create <name>" : "Create a kit with /kits create <name>"));
        display.setItem(47, named(favouritesOnly ? Items.NETHER_STAR.getDefaultInstance() : Items.GOLD_INGOT.getDefaultInstance(),
            favouritesOnly ? "★ Showing favourites • Click for all" : "☆ Click to show favourites"));
        display.setItem(48, named(Items.ENCHANTED_BOOK.getDefaultInstance(), "Category filter: " + categoryFilter + " • Click to cycle"));
        display.setItem(49, named(Items.COMPASS.getDefaultInstance(),
            (hiddenOnly ? "Hidden collection" : (favouritesOnly ? "Favourite kits" : "All kits"))
                + " • " + allNames.size() + " kits • Page " + (page + 1) + "/" + pageCount));
        display.setItem(50, named(Items.PAPER.getDefaultInstance(), "Shift-click any kit to favourite it"));
        display.setItem(51, named(Items.ENDER_EYE.getDefaultInstance(), "🎲 Random kit • Roll the dice"));
        display.setItem(52, named(Items.PAPER.getDefaultInstance(), "Click a kit to equip it"));
        display.setItem(53, named(Items.ARROW.getDefaultInstance(), "Next page"));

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
                            openKitsMenu(player, server, page - 1, favouritesOnly, categoryFilter, hiddenOnly);
                            return;
                        }
                        if (slotId == 53 && page + 1 < pageCount) {
                            openKitsMenu(player, server, page + 1, favouritesOnly, categoryFilter, hiddenOnly);
                            return;
                        }
                        if (slotId == 47) {
                            openKitsMenu(player, server, 0, !favouritesOnly, categoryFilter, hiddenOnly);
                            return;
                        }
                        if (slotId == 48) {
                            int next = (KIT_CATEGORIES.indexOf(categoryFilter) + 1) % KIT_CATEGORIES.size();
                            openKitsMenu(player, server, 0, favouritesOnly, KIT_CATEGORIES.get(next), hiddenOnly);
                            return;
                        }
                        if (slotId == 51) {
                            equipRandomKit(player, server);
                            player.closeContainer();
                            return;
                        }
                        int kitIndex = slotId - firstKitSlot;
                        if (kitIndex >= 0 && kitIndex < names.size()) {
                            String kitName = names.get(kitIndex);
                            if (clickType == ClickType.QUICK_MOVE) {
                                Set<String> saved = favourites(player);
                                if (!saved.add(kitName)) {
                                    saved.remove(kitName);
                                    player.sendSystemMessage(Component.literal("Removed '" + kitName + "' from favourites."));
                                } else {
                                    player.sendSystemMessage(Component.literal("Added '" + kitName + "' to favourites."));
                                }
                                saveFavourites();
                                openKitsMenu(player, server, page, favouritesOnly, categoryFilter, hiddenOnly);
                            } else {
                                equipKit(player, server, kitName);
                                player.closeContainer();
                            }
                        }
                        return;
                    }
                    super.clicked(slotId, button, clickType, clickedPlayer);
                }
            }, Component.literal(hiddenOnly ? "KitCraft — Hidden Kits • Page " + (page + 1) : "KitCraft — Kits • Page " + (page + 1))));
        return Command.SINGLE_SUCCESS;
    }

    private int openCreateMenu(ServerPlayer player, MinecraftServer server, String name) {
        return openCreateMenu(player, server, name, false);
    }

    private int openCreateMenu(ServerPlayer player, MinecraftServer server, String name, boolean hidden) {
        SimpleContainer display = new SimpleContainer(27) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) { return slot == 13; }
            @Override public boolean canTakeItem(Container container, int slot, ItemStack stack) { return slot == 13; }
        };
        for (int i = 0; i < 27; i++) {
            display.setItem(i, named(Items.GRAY_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        }
        display.setItem(13, ItemStack.EMPTY);
        display.setItem(22, named(Items.EMERALD_BLOCK.getDefaultInstance(), "✓ SAVE KIT"));
        display.setItem(4, named(Items.NAME_TAG.getDefaultInstance(), "✦ Kit: " + name));
        display.setItem(10, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(11, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(12, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(14, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(15, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(16, named(Items.LIGHT_BLUE_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(13, named(Items.CHEST.getDefaultInstance(), "Place kit icon here"));
        display.setItem(20, named(Items.PAPER.getDefaultInstance(), "Choose an item as the kit's menu icon"));
        display.setItem(24, named(Items.EMERALD.getDefaultInstance(), "Click SAVE KIT when ready"));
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
                            JsonObject savedKit = encodeKit(serverPlayer, server, logo);
                            if (hidden) savedKit.addProperty("hidden", true);
                            KITS.put(name.toLowerCase(Locale.ROOT), savedKit);
                            save(server);
                            display.removeItemNoUpdate(13);
                            serverPlayer.sendSystemMessage(Component.literal(hidden
                                ? "Saved hidden kit '" + name + "'. It will not appear in /kits."
                                : "Saved kit '" + name + "'."));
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
            items.add(encodeStack(ops, inv.getItem(i)));
        }
        kit.add("inventory", items);
        JsonArray armour = new JsonArray();
        for (EquipmentSlot slot : ARMOUR_SLOTS) {
            armour.add(encodeStack(ops, player.getItemBySlot(slot)));
        }
        kit.add("armour", armour);
        kit.add("offhand", encodeStack(ops, player.getItemBySlot(EquipmentSlot.OFFHAND)));
        kit.add("logo", ItemStack.CODEC.encodeStart(ops, logo.copy()).getOrThrow());
        return kit;
    }

    // ItemStack.CODEC rejects empty stacks, so represent empty inventory slots as {} in JSON.
    private com.google.gson.JsonElement encodeStack(DynamicOps<com.google.gson.JsonElement> ops, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return new JsonObject();
        return ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
    }

    private ItemStack decodeStack(DynamicOps<com.google.gson.JsonElement> ops, com.google.gson.JsonElement data) {
        if (data == null || data.isJsonNull() || (data.isJsonObject() && data.getAsJsonObject().size() == 0)) {
            return ItemStack.EMPTY;
        }
        return ItemStack.CODEC.parse(ops, data).getOrThrow();
    }

    private int equipRandomKit(ServerPlayer player, MinecraftServer server) {
        Map<String, JsonObject> secretKits = createSecretKits(server);
        List<Map.Entry<String, JsonObject>> regular = new ArrayList<>();
        List<Map.Entry<String, JsonObject>> secret = new ArrayList<>(secretKits.entrySet());
        for (var entry : KITS.entrySet()) {
            if (isHidden(entry.getValue())) secret.add(entry);
            else regular.add(entry);
        }

        if (regular.isEmpty() && secret.isEmpty()) {
            player.sendSystemMessage(Component.literal("There are no kits to choose from yet."));
            return 0;
        }

        boolean chooseSecret = regular.isEmpty() || (!secret.isEmpty() && server.overworld().random.nextInt(100) < secretChance);
        List<Map.Entry<String, JsonObject>> choices = chooseSecret ? secret : regular;
        if (choices.isEmpty()) choices = regular.isEmpty() ? secret : regular;
        var selected = choices.get(server.overworld().random.nextInt(choices.size()));
        boolean secretSelection = isHidden(selected.getValue()) || secretKits.containsKey(selected.getKey());
        player.sendSystemMessage(Component.literal(
            secretSelection ? "✨ Secret kit discovered: " + selected.getKey() + "!" :
                "Randomly selected kit: " + selected.getKey()
        ));
        return equipKitData(player, server, selected.getKey(), selected.getValue());
    }

    // These built-in kits are generated in memory only: they are never saved to kits.json
    // and are deliberately excluded from the /kits menu.
    private Map<String, JsonObject> createSecretKits(MinecraftServer server) {
        Map<String, JsonObject> secret = new LinkedHashMap<>();

        ItemStack[] slots;
        ItemStack[] armour;

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.DIAMOND_SWORD);
        slots[1] = new ItemStack(Items.ENDER_PEARL, 8);
        slots[2] = new ItemStack(Items.GOLDEN_APPLE, 4);
        slots[3] = new ItemStack(Items.COBWEB, 16);
        armour = armour(Items.DIAMOND_BOOTS, Items.DIAMOND_LEGGINGS, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_HELMET);
        secret.put("Shadow Striker", secretKit(server, slots, armour, new ItemStack(Items.SHIELD)));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.BOW);
        slots[1] = new ItemStack(Items.ARROW, 64);
        slots[2] = new ItemStack(Items.IRON_SWORD);
        slots[3] = new ItemStack(Items.COOKED_BEEF, 16);
        armour = armour(Items.CHAINMAIL_BOOTS, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_HELMET);
        secret.put("Sky Ranger", secretKit(server, slots, armour, ItemStack.EMPTY));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.IRON_SWORD);
        slots[1] = new ItemStack(Items.GOLDEN_APPLE, 8);
        slots[2] = new ItemStack(Items.COOKED_BEEF, 32);
        slots[3] = new ItemStack(Items.IRON_BLOCK, 32);
        armour = armour(Items.IRON_BOOTS, Items.IRON_LEGGINGS, Items.IRON_CHESTPLATE, Items.IRON_HELMET);
        secret.put("Iron Fortress", secretKit(server, slots, armour, new ItemStack(Items.SHIELD)));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.TRIDENT);
        slots[1] = new ItemStack(Items.FISHING_ROD);
        slots[2] = new ItemStack(Items.GOLDEN_CARROT, 16);
        slots[3] = new ItemStack(Items.WATER_BUCKET);
        armour = armour(Items.DIAMOND_BOOTS, Items.IRON_LEGGINGS, Items.DIAMOND_CHESTPLATE, Items.IRON_HELMET);
        secret.put("Tide Caller", secretKit(server, slots, armour, new ItemStack(Items.SHIELD)));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.CROSSBOW);
        slots[1] = new ItemStack(Items.ARROW, 64);
        slots[2] = new ItemStack(Items.FIREWORK_ROCKET, 16);
        slots[3] = new ItemStack(Items.STONE_SWORD);
        armour = armour(Items.IRON_BOOTS, Items.IRON_LEGGINGS, Items.CHAINMAIL_CHESTPLATE, Items.IRON_HELMET);
        secret.put("Bolt Specialist", secretKit(server, slots, armour, new ItemStack(Items.SHIELD)));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.DIAMOND_AXE);
        slots[1] = new ItemStack(Items.DIAMOND_PICKAXE);
        slots[2] = new ItemStack(Items.COBBLED_DEEPSLATE, 64);
        slots[3] = new ItemStack(Items.GOLDEN_APPLE, 4);
        slots[4] = new ItemStack(Items.IRON_SWORD);
        armour = armour(Items.IRON_BOOTS, Items.IRON_LEGGINGS, Items.IRON_CHESTPLATE, Items.IRON_HELMET);
        secret.put("Battle Builder", secretKit(server, slots, armour, ItemStack.EMPTY));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.DIAMOND_SWORD);
        slots[1] = new ItemStack(Items.ENDER_PEARL, 16);
        slots[2] = new ItemStack(Items.CHORUS_FRUIT, 16);
        slots[3] = new ItemStack(Items.OBSIDIAN, 16);
        armour = armour(Items.DIAMOND_BOOTS, Items.DIAMOND_LEGGINGS, Items.IRON_CHESTPLATE, Items.DIAMOND_HELMET);
        secret.put("Ender Nomad", secretKit(server, slots, armour, new ItemStack(Items.TOTEM_OF_UNDYING)));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.SNOWBALL, 32);
        slots[1] = new ItemStack(Items.BOW);
        slots[2] = new ItemStack(Items.ARROW, 64);
        slots[3] = new ItemStack(Items.IRON_SWORD);
        armour = armour(Items.IRON_BOOTS, Items.IRON_LEGGINGS, Items.IRON_CHESTPLATE, Items.CHAINMAIL_HELMET);
        secret.put("Snow Scout", secretKit(server, slots, armour, ItemStack.EMPTY));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.NETHERITE_SWORD);
        slots[1] = new ItemStack(Items.GOLDEN_APPLE, 8);
        slots[2] = new ItemStack(Items.ENDER_PEARL, 8);
        slots[3] = new ItemStack(Items.TOTEM_OF_UNDYING);
        armour = armour(Items.NETHERITE_BOOTS, Items.NETHERITE_LEGGINGS, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_HELMET);
        secret.put("Hidden Champion", secretKit(server, slots, armour, new ItemStack(Items.SHIELD)));

        slots = new ItemStack[36];
        slots[0] = new ItemStack(Items.MACE);
        slots[1] = new ItemStack(Items.WIND_CHARGE, 16);
        slots[2] = new ItemStack(Items.GOLDEN_APPLE, 4);
        slots[3] = new ItemStack(Items.IRON_SWORD);
        armour = armour(Items.DIAMOND_BOOTS, Items.IRON_LEGGINGS, Items.DIAMOND_CHESTPLATE, Items.IRON_HELMET);
        secret.put("Breeze Brawler", secretKit(server, slots, armour, new ItemStack(Items.SHIELD)));

        return secret;
    }

    private ItemStack[] armour(net.minecraft.world.item.Item boots,
                               net.minecraft.world.item.Item leggings,
                               net.minecraft.world.item.Item chestplate,
                               net.minecraft.world.item.Item helmet) {
        return new ItemStack[] {
            new ItemStack(boots), new ItemStack(leggings),
            new ItemStack(chestplate), new ItemStack(helmet)
        };
    }

    private JsonObject secretKit(MinecraftServer server, ItemStack[] inventory,
                                 ItemStack[] armour, ItemStack offhand) {
        DynamicOps<com.google.gson.JsonElement> registryOps = ops(server);
        JsonObject kit = new JsonObject();
        JsonArray items = new JsonArray();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = i < inventory.length && inventory[i] != null
                ? inventory[i] : ItemStack.EMPTY;
            items.add(encodeStack(registryOps, stack));
        }
        kit.add("inventory", items);
        JsonArray armourItems = new JsonArray();
        for (int i = 0; i < ARMOUR_SLOTS.length; i++) {
            ItemStack stack = i < armour.length && armour[i] != null ? armour[i] : ItemStack.EMPTY;
            armourItems.add(encodeStack(registryOps, stack));
        }
        kit.add("armour", armourItems);
        kit.add("offhand", encodeStack(registryOps, offhand));
        return kit;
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


    private boolean isHidden(JsonObject kit) {
        return kit != null && kit.has("hidden") && kit.get("hidden").isJsonPrimitive()
            && kit.get("hidden").getAsBoolean();
    }

    private String categoryOf(JsonObject kit) {
        if (kit == null || !kit.has("category") || !kit.get("category").isJsonPrimitive()) return "Custom";
        String value = kit.get("category").getAsString();
        return KIT_CATEGORIES.contains(value) && !"All".equals(value) ? value : "Custom";
    }

    private int setKitCategory(ServerPlayer player, MinecraftServer server, String name, String category) {
        String key = name.toLowerCase(Locale.ROOT);
        JsonObject kit = KITS.get(key);
        if (kit == null) {
            player.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }
        String normalized = KIT_CATEGORIES.stream().filter(value -> value.equalsIgnoreCase(category) && !"All".equals(value))
            .findFirst().orElse(null);
        if (normalized == null) {
            player.sendSystemMessage(Component.literal("Category must be PvP, Ranged, Tank, Special, or Custom."));
            return 0;
        }
        kit.addProperty("category", normalized);
        save(server);
        player.sendSystemMessage(Component.literal("Set '" + name + "' category to " + normalized + "."));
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
        return equipKitData(player, server, name, kit);
    }

    private int equipKitData(ServerPlayer player, MinecraftServer server, String name, JsonObject kit) {
        try {
            DynamicOps<com.google.gson.JsonElement> ops = ops(server);
            Inventory inv = player.getInventory();
            String statsKey = name.toLowerCase(Locale.ROOT);
            KIT_EQUIP_COUNTS.merge(statsKey, 1L, Long::sum);
            saveStats();
            JsonArray items = kit.getAsJsonArray("inventory");
            JsonArray armour = kit.getAsJsonArray("armour");
            ItemStack[] decodedItems = new ItemStack[36];
            for (int i = 0; i < Math.min(36, items.size()); i++) {
                decodedItems[i] = decodeStack(ops, items.get(i));
            }
            ItemStack[] decodedArmour = new ItemStack[ARMOUR_SLOTS.length];
            for (int i = 0; i < Math.min(ARMOUR_SLOTS.length, armour.size()); i++) {
                decodedArmour[i] = decodeStack(ops, armour.get(i));
            }
            ItemStack offhand = decodeStack(ops, kit.get("offhand"));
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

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
import net.minecraft.server.players.NameAndId;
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
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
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
    private static final Logger LOGGER = LoggerFactory.getLogger("InoArmoury");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, JsonObject> KITS = new LinkedHashMap<>();
    private static final List<String> KIT_CATEGORIES = List.of("All", "PvP", "Ranged", "Tank", "Special", "Custom");
    private static final EquipmentSlot[] ARMOUR_SLOTS = {
        EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };
    private static Path dataFile;
    private static Path favouritesFile;
    private static Path statsFile;
    private static final Map<String, Long> KIT_EQUIP_COUNTS = new HashMap<>();
    private static final Map<UUID, Set<String>> FAVOURITES = new HashMap<>();

    private static boolean isOperator(net.minecraft.commands.CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player
            && source.getServer().getPlayerList().isOp(new NameAndId(player.getGameProfile()));
    }

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(Commands.literal("kit")
                .executes(ctx -> openKitsMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer()))
                .then(Commands.literal("create")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> openCreateMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                            StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("hidden").requires(KitCraft::isOperator)
                    .executes(ctx -> openHiddenKitsMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer()))
                    .then(Commands.literal("create")
                        .then(Commands.argument("name", StringArgumentType.word())
                            .executes(ctx -> openCreateMenu(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                                StringArgumentType.getString(ctx, "name"), true)))))
                .then(Commands.literal("delete").requires(KitCraft::isOperator)
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> deleteKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("protect").requires(KitCraft::isOperator)
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> setKitProtection(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                            StringArgumentType.getString(ctx, "name"), true))))
                .then(Commands.literal("unprotect").requires(KitCraft::isOperator)
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> setKitProtection(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                            StringArgumentType.getString(ctx, "name"), false))))
                .then(Commands.literal("equip")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> equipKit(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("category").requires(KitCraft::isOperator)
                    .then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("category", StringArgumentType.word())
                            .executes(ctx -> setKitCategory(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                                StringArgumentType.getString(ctx, "name"), StringArgumentType.getString(ctx, "category"))))))
                .then(Commands.literal("stats")
                    .executes(ctx -> showStats(ctx.getSource().getPlayerOrException(), null))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> showStats(ctx.getSource().getPlayerOrException(),
                            StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("random")
                    .executes(ctx -> equipRandomKit(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer()))
                    .then(Commands.literal("all").requires(KitCraft::isOperator)
                        .executes(ctx -> equipRandomKitToEveryone(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer())))
                    .then(Commands.literal("create").requires(KitCraft::isOperator)
                        .then(Commands.argument("name", StringArgumentType.word())
                            .executes(ctx -> openCreateMenu(ctx.getSource().getPlayerOrException(),
                                ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name"), false, true))))
                    .then(Commands.literal("list").requires(KitCraft::isOperator)
                        .executes(ctx -> listRandomKits(ctx.getSource().getPlayerOrException())))
                    .then(Commands.literal("manage").requires(KitCraft::isOperator)
                        .executes(ctx -> openRandomKitManager(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer())))
                    .then(Commands.literal("rarity").requires(KitCraft::isOperator)
                        .then(Commands.argument("name", StringArgumentType.word())
                            .then(Commands.argument("tier", StringArgumentType.word())
                                .executes(ctx -> setRandomRarity(ctx.getSource().getPlayerOrException(), ctx.getSource().getServer(),
                                    StringArgumentType.getString(ctx, "name"), StringArgumentType.getString(ctx, "tier")))))))
                .then(Commands.literal("all").requires(KitCraft::isOperator)
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> equipKitToEveryone(ctx.getSource().getPlayerOrException(),
                            ctx.getSource().getServer(), StringArgumentType.getString(ctx, "name")))))));
        ServerLifecycleEvents.SERVER_STARTED.register(this::load);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { save(server); saveFavourites(); saveStats(); });
    }

    private void migrateLegacyFile(Path oldFile, Path newFile) {
        if (Files.exists(newFile) || !Files.exists(oldFile)) return;
        try {
            Files.createDirectories(newFile.getParent());
            Files.copy(oldFile, newFile);
            LOGGER.info("Migrated legacy kit data from {}", oldFile);
        } catch (IOException e) {
            LOGGER.error("Could not migrate legacy kit data from {}", oldFile, e);
        }
    }

    private void load(MinecraftServer server) {
        Path worldData = server.getWorldPath(LevelResource.ROOT).resolve("data");
        Path legacyData = worldData.resolve("kitcraft");
        Path currentData = worldData.resolve("inoarmoury");
        migrateLegacyFile(legacyData.resolve("kits.json"), currentData.resolve("kits.json"));
        migrateLegacyFile(legacyData.resolve("favourites.json"), currentData.resolve("favourites.json"));
        migrateLegacyFile(legacyData.resolve("stats.json"), currentData.resolve("stats.json"));
        dataFile = currentData.resolve("kits.json");
        KITS.clear();
        favouritesFile = dataFile.getParent().resolve("favourites.json");
        statsFile = dataFile.getParent().resolve("stats.json");
        if (Files.exists(dataFile)) {
            try {
                JsonObject root = GSON.fromJson(Files.readString(dataFile), JsonObject.class);
                if (root != null) {
                    for (var entry : root.entrySet()) {
                        if (entry.getValue().isJsonObject()) KITS.put(entry.getKey(), entry.getValue().getAsJsonObject());
                    }
                }
            } catch (Exception e) {
                LOGGER.error("Ino Armoury could not load kits", e);
            }
        }

        // Load the permanent Hidden and Random collections bundled inside the mod JAR.
        // Bundled definitions take precedence over same-named world entries so they
        // cannot be replaced by editing the local kits.json file.
        try (var bundledStream = KitCraft.class.getResourceAsStream("/data/inoarmoury/builtin_kits.json")) {
            if (bundledStream == null) {
                LOGGER.error("Bundled Ino Armoury kit collection is missing from the mod JAR.");
            } else {
                JsonObject bundledRoot = GSON.fromJson(
                    new java.io.InputStreamReader(bundledStream, java.nio.charset.StandardCharsets.UTF_8),
                    JsonObject.class
                );
                if (bundledRoot != null) {
                    for (var entry : bundledRoot.entrySet()) {
                        if (entry.getValue().isJsonObject()) {
                            JsonObject kit = entry.getValue().getAsJsonObject();
                            kit.addProperty("protected", true);
                            KITS.put(entry.getKey().toLowerCase(Locale.ROOT), kit);
                        }
                    }
                    LOGGER.info("Loaded {} permanent built-in Hidden and Random Kits.", bundledRoot.size());
                }
            }
        } catch (Exception e) {
            LOGGER.error("Ino Armoury could not load its bundled kit collection", e);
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
                LOGGER.error("Ino Armoury could not load kit statistics", e);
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
                LOGGER.error("Ino Armoury could not load favourites", e);
            }
        }
    }

    private void save(MinecraftServer server) {
        if (dataFile == null) return;
        try {
            Files.createDirectories(dataFile.getParent());
            JsonObject root = new JsonObject();
            KITS.forEach(root::add);
            Path temporaryFile = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            Path backupFile = dataFile.resolveSibling(dataFile.getFileName() + ".bak");
            if (Files.exists(dataFile)) {
                Files.copy(dataFile, backupFile, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(temporaryFile, GSON.toJson(root));
            try {
                Files.move(temporaryFile, dataFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporaryFile, dataFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("Ino Armoury could not save kits", e);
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
            LOGGER.error("Ino Armoury could not save favourites", e);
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
            LOGGER.error("Ino Armoury could not save kit statistics", e);
        }
    }

    private int showStats(ServerPlayer player, String requestedName) {
        if (requestedName != null) {
            String key = requestedName.toLowerCase(Locale.ROOT);
            long count = KIT_EQUIP_COUNTS.getOrDefault(key, 0L);
            player.sendSystemMessage(Component.literal("Kit statistics — " + requestedName + ": " + count + " equips."));
            return Command.SINGLE_SUCCESS;
        }
        player.sendSystemMessage(Component.literal("§6Ino Armoury statistics — most equipped kits"));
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
        allNames.removeIf(name -> isHidden(KITS.get(name)) != hiddenOnly || isRandomKit(KITS.get(name)));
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
        ItemStack accent = named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        for (int i = 0; i < menuSize; i++) display.setItem(i, trim.copy());

        // Branded header with a distinct accent for the hidden-kit collection.
        for (int i = 0; i < 9; i++) display.setItem(i, accent.copy());
        display.setItem(1, named(Items.AMETHYST_SHARD.getDefaultInstance(), hiddenOnly ? "SECRET COLLECTION" : "KIT LIBRARY"));
        display.setItem(3, named(Items.REDSTONE.getDefaultInstance(), "INO ARMOURY"));
        display.setItem(4, named(Items.NETHER_STAR.getDefaultInstance(), hiddenOnly ? "✦ HIDDEN KITS ✦" : "✦ CHOOSE YOUR KIT ✦"));
        display.setItem(5, named(Items.EMERALD.getDefaultInstance(), names.size() + " kits on this page"));
        display.setItem(7, named(Items.AMETHYST_SHARD.getDefaultInstance(), "Click a kit to preview"));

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
                    + "  •  " + kitCategory + "  •  Click to preview  •  Shift-click to favourite"));
        }

        if (allNames.isEmpty()) {
            display.setItem(22, named(Items.BARRIER.getDefaultInstance(),
                favouritesOnly ? "No favourite kits yet" : (hiddenOnly ? "No hidden kits created yet" : "No kits created yet")));
        }

        // Footer controls: clear icons and concise descriptions.
        for (int i = 45; i < 54; i++) display.setItem(i, accent.copy());
        display.setItem(45, named(Items.ARROW.getDefaultInstance(), "Previous page"));
        display.setItem(46, named(Items.WRITABLE_BOOK.getDefaultInstance(),
            hiddenOnly ? "Create a hidden kit with /kit hidden create <name>" : "Create a kit with /kit create <name>"));
        display.setItem(47, named(favouritesOnly ? Items.NETHER_STAR.getDefaultInstance() : Items.GOLD_INGOT.getDefaultInstance(),
            favouritesOnly ? "★ Showing favourites • Click for all" : "☆ Click to show favourites"));
        display.setItem(48, named(Items.ENCHANTED_BOOK.getDefaultInstance(), "Category filter: " + categoryFilter + " • Click to cycle"));
        display.setItem(49, named(Items.COMPASS.getDefaultInstance(),
            (hiddenOnly ? "Hidden collection" : (favouritesOnly ? "Favourite kits" : "All kits"))
                + " • " + allNames.size() + " kits • Page " + (page + 1) + "/" + pageCount));
        display.setItem(50, named(Items.PAPER.getDefaultInstance(), "Shift-click any kit to favourite it"));
        display.setItem(51, named(Items.ENDER_EYE.getDefaultInstance(), "🎲 Choose a random kit"));
        display.setItem(52, named(Items.PAPER.getDefaultInstance(), "Click a kit to preview it"));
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
                        if (slotId == 51) {
                            equipRandomKit(player, server);
                            player.closeContainer();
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
                                openKitPreview(player, server, kitName, hiddenOnly);
                            }
                        }
                        return;
                    }
                    super.clicked(slotId, button, clickType, clickedPlayer);
                }
            }, Component.literal(hiddenOnly ? "Ino Armoury — Hidden Kits • Page " + (page + 1) : "Ino Armoury — Kits • Page " + (page + 1))));
        return Command.SINGLE_SUCCESS;
    }

    private int openKitPreview(ServerPlayer player, MinecraftServer server, String name, boolean hiddenOnly) {
        JsonObject kit = KITS.get(name.toLowerCase(Locale.ROOT));
        if (kit == null) {
            player.sendSystemMessage(Component.literal("That kit no longer exists."));
            return 0;
        }
        SimpleContainer display = new SimpleContainer(54) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) { return false; }
            @Override public boolean canTakeItem(Container container, int slot, ItemStack stack) { return false; }
        };
        ItemStack black = named(Items.BLACK_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        ItemStack red = named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        for (int i = 0; i < 54; i++) display.setItem(i, black.copy());
        for (int i = 0; i < 9; i++) display.setItem(i, red.copy());
        display.setItem(0, named(Items.BOOK.getDefaultInstance(), "KIT PREVIEW"));
        display.setItem(7, named(Items.NETHER_STAR.getDefaultInstance(), "§c§l" + name.toUpperCase(Locale.ROOT)));
        display.setItem(8, named(Items.PAPER.getDefaultInstance(), "Category: " + categoryOf(kit)));
        try {
            DynamicOps<com.google.gson.JsonElement> registryOps = ops(server);
            JsonArray armour = kit.getAsJsonArray("armour");
            int[] armourSlots = {1, 2, 3, 4};
            for (int i = 0; i < Math.min(armour.size(), armourSlots.length); i++) {
                ItemStack stack = decodeStack(registryOps, armour.get(i));
                if (!stack.isEmpty()) display.setItem(armourSlots[i], stack);
            }
            ItemStack offhand = decodeStack(registryOps, kit.get("offhand"));
            if (!offhand.isEmpty()) display.setItem(5, offhand);
            JsonArray kitInventory = kit.getAsJsonArray("inventory");
            for (int i = 0; i < Math.min(36, kitInventory.size()); i++) {
                ItemStack stack = decodeStack(registryOps, kitInventory.get(i));
                if (!stack.isEmpty()) display.setItem(9 + i, stack);
            }
        } catch (Exception e) {
            LOGGER.error("Could not build preview for kit '{}'", name, e);
            player.sendSystemMessage(Component.literal("Could not preview that kit. Check the server log."));
            return 0;
        }
        for (int i = 45; i < 54; i++) display.setItem(i, red.copy());
        display.setItem(47, named(Items.ARROW.getDefaultInstance(), "Back to kit library"));
        display.setItem(49, named(Items.EMERALD_BLOCK.getDefaultInstance(), "EQUIP THIS KIT"));
        display.setItem(51, named(Items.PAPER.getDefaultInstance(), "Preview only — your inventory is unchanged"));
        player.openMenu(new SimpleMenuProvider((id, inventoryView, ignored) ->
            new ChestMenu(MenuType.GENERIC_9x6, id, inventoryView, display, 6) {
                @Override public void clicked(int slotId, int button, ClickType clickType, Player clickedPlayer) {
                    if (slotId == 47) {
                        if (hiddenOnly) openHiddenKitsMenu(player, server);
                        else openKitsMenu(player, server);
                        return;
                    }
                    if (slotId == 49) {
                        equipKit(player, server, name);
                        player.closeContainer();
                        return;
                    }
                    if (slotId >= 0 && slotId < 54) return;
                    super.clicked(slotId, button, clickType, clickedPlayer);
                }
            }, Component.literal("Ino Armoury — Preview: " + name)));
        return Command.SINGLE_SUCCESS;
    }

    private int openCreateMenu(ServerPlayer player, MinecraftServer server, String name) {
        return openCreateMenu(player, server, name, false);
    }

    private int openCreateMenu(ServerPlayer player, MinecraftServer server, String name, boolean hidden) {
        return openCreateMenu(player, server, name, hidden, false);
    }

    private int openCreateMenu(ServerPlayer player, MinecraftServer server, String name, boolean hidden, boolean randomKit) {
        String kitKey = name.toLowerCase(Locale.ROOT);
        if (isProtected(KITS.get(kitKey))) {
            player.sendSystemMessage(Component.literal("That kit is protected. Use /kit unprotect " + name + " before replacing it."));
            return 0;
        }
        SimpleContainer display = new SimpleContainer(27) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) { return slot == 13; }
            @Override public boolean canTakeItem(Container container, int slot, ItemStack stack) { return slot == 13; }
        };
        for (int i = 0; i < 27; i++) {
            display.setItem(i, named(Items.BLACK_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        }
        display.setItem(13, ItemStack.EMPTY);
        display.setItem(22, named(Items.EMERALD_BLOCK.getDefaultInstance(), "✓ SAVE KIT"));
        display.setItem(4, named(Items.NAME_TAG.getDefaultInstance(), "✦ Kit: " + name));
        display.setItem(10, named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(11, named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(12, named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(14, named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(15, named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " "));
        display.setItem(16, named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " "));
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
                            String kitKey = name.toLowerCase(Locale.ROOT);
                            if (isProtected(KITS.get(kitKey))) {
                                serverPlayer.sendSystemMessage(Component.literal("That kit became protected and cannot be overwritten."));
                                return;
                            }
                            serverPlayer.getInventory().add(logo.copy());
                            JsonObject savedKit = encodeKit(serverPlayer, server, logo);
                            if (hidden) savedKit.addProperty("hidden", true);
                            if (randomKit) savedKit.addProperty("random", true);
                            KITS.put(name.toLowerCase(Locale.ROOT), savedKit);
                            save(server);
                            display.removeItemNoUpdate(13);
                            serverPlayer.sendSystemMessage(Component.literal(randomKit
                                ? "Saved random-pool kit '" + name + "'. Admins can manage it with /kit random list."
                                : (hidden
                                    ? "Saved hidden kit '" + name + "'. It will not appear in /kit."
                                    : "Saved kit '" + name + "'.")));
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
            }, Component.literal((randomKit ? "Create Random Kit — " : "Create Kit — ") + name)));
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

    private static final Map<String, Integer> RANDOM_RARITY_WEIGHTS = Map.of(
        "Basic", 5000, "Uncommon", 2000, "Rare", 1500, "Epic", 1000, "Legendary", 450, "Divine", 50
    );

    private int setRandomRarity(ServerPlayer player, MinecraftServer server, String name, String tier) {
        String key = name.toLowerCase(Locale.ROOT);
        JsonObject kit = KITS.get(key);
        if (kit == null || !isRandomKit(kit)) {
            player.sendSystemMessage(Component.literal("That random kit does not exist."));
            return 0;
        }
        String normalized = RANDOM_RARITY_WEIGHTS.keySet().stream()
            .filter(value -> value.equalsIgnoreCase(tier)).findFirst().orElse(null);
        if (normalized == null) {
            player.sendSystemMessage(Component.literal("Rarity must be Basic, Uncommon, Rare, Epic, Legendary, or Divine."));
            return 0;
        }
        kit.addProperty("rarity", normalized);
        save(server);
        player.sendSystemMessage(Component.literal("Set random kit '" + name + "' rarity to " + normalized + "."));
        return Command.SINGLE_SUCCESS;
    }

    private int equipRandomKit(ServerPlayer player, MinecraftServer server) {
        Map<String, List<Map.Entry<String, JsonObject>>> tiers = new LinkedHashMap<>();
        for (String tier : RANDOM_RARITY_WEIGHTS.keySet()) tiers.put(tier, new ArrayList<>());
        for (Map.Entry<String, JsonObject> entry : KITS.entrySet()) {
            if (!isRandomKit(entry.getValue())) continue;
            String rarity = entry.getValue().has("rarity") ? entry.getValue().get("rarity").getAsString() : "Basic";
            if (!tiers.containsKey(rarity)) rarity = "Basic";
            tiers.get(rarity).add(entry);
        }
        int availableWeight = 0;
        for (String tier : tiers.keySet()) {
            if (!tiers.get(tier).isEmpty()) availableWeight += RANDOM_RARITY_WEIGHTS.get(tier);
        }
        if (availableWeight == 0) {
            player.sendSystemMessage(Component.literal("No admin-created random kits are available yet."));
            return 0;
        }
        int roll = server.overworld().random.nextInt(availableWeight);
        String selectedTier = "Basic";
        for (String tier : tiers.keySet()) {
            if (tiers.get(tier).isEmpty()) continue;
            roll -= RANDOM_RARITY_WEIGHTS.get(tier);
            if (roll < 0) {
                selectedTier = tier;
                break;
            }
        }
        List<Map.Entry<String, JsonObject>> selectedTierKits = tiers.get(selectedTier);
        Map.Entry<String, JsonObject> selected = selectedTierKits.get(server.overworld().random.nextInt(selectedTierKits.size()));
        if ("Divine".equals(selectedTier)) {
            server.getPlayerList().broadcastSystemMessage(
                Component.literal("★ " + player.getGameProfile().name() + " has received a DIVINE kit: " + selected.getKey() + "! ★")
                    .withStyle(net.minecraft.ChatFormatting.RED), false);
        } else if ("Legendary".equals(selectedTier)) {
            server.getPlayerList().broadcastSystemMessage(
                Component.literal("★ " + player.getGameProfile().name() + " has received a LEGENDARY kit: " + selected.getKey() + "! ★")
                    .withStyle(net.minecraft.ChatFormatting.GOLD), false);
        } else {
            player.sendSystemMessage(Component.literal("🎲 " + selectedTier + " random kit: " + selected.getKey()));
        }
        return equipKitData(player, server, selected.getKey(), selected.getValue());
    }

    private int openRandomKitManager(ServerPlayer player, MinecraftServer server) {
        return openRandomKitManager(player, server, 0);
    }

    private int openRandomKitManager(ServerPlayer player, MinecraftServer server, int requestedPage) {
        if (!server.getPlayerList().isOp(new NameAndId(player.getGameProfile()))) {
            player.sendSystemMessage(Component.literal("You do not have permission to manage Random Kits."));
            return 0;
        }
        List<String> allNames = KITS.entrySet().stream()
            .filter(entry -> isRandomKit(entry.getValue()))
            .map(Map.Entry::getKey)
            .sorted()
            .toList();
        final int firstKitSlot = 9;
        final int pageSize = 36;
        int pageCount = Math.max(1, (allNames.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        int from = page * pageSize;
        List<String> names = new ArrayList<>(allNames.subList(from, Math.min(from + pageSize, allNames.size())));
        SimpleContainer display = new SimpleContainer(54) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) { return false; }
            @Override public boolean canTakeItem(Container container, int slot, ItemStack stack) { return false; }
        };
        ItemStack trim = named(Items.BLACK_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        ItemStack accent = named(Items.RED_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        for (int i = 0; i < 54; i++) display.setItem(i, trim.copy());
        for (int i = 0; i < 9; i++) display.setItem(i, accent.copy());
        display.setItem(1, named(Items.NETHER_STAR.getDefaultInstance(), "RANDOM KIT MANAGEMENT"));
        display.setItem(4, named(Items.REDSTONE.getDefaultInstance(), "INO ARMOURY • ADMIN"));
        display.setItem(7, named(Items.PAPER.getDefaultInstance(), "Click a kit to cycle rarity • Kits are locked"));
        for (int i = 0; i < names.size(); i++) {
            String kitName = names.get(i);
            JsonObject kit = KITS.get(kitName);
            String rarity = kit.has("rarity") ? kit.get("rarity").getAsString() : "Basic";
            ItemStack icon = Items.CHEST.getDefaultInstance();
            try {
                if (kit.has("logo")) icon = ItemStack.CODEC.parse(ops(server), kit.get("logo")).getOrThrow();
            } catch (Exception e) {
                LOGGER.warn("Could not load random-kit icon for '{}'", kitName, e);
            }
            display.setItem(firstKitSlot + i, named(icon,
                kitName + " • " + rarity + " • Click: change rarity • LOCKED"));
        }
        if (allNames.isEmpty()) {
            display.setItem(22, named(Items.BARRIER.getDefaultInstance(), "No Random Kits yet"));
        }
        for (int i = 45; i < 54; i++) display.setItem(i, accent.copy());
        display.setItem(45, named(Items.ARROW.getDefaultInstance(), "Previous page"));
        display.setItem(47, named(Items.WRITABLE_BOOK.getDefaultInstance(), "Create with /kit random create <name>"));
        display.setItem(49, named(Items.COMPASS.getDefaultInstance(),
            "Random Kits: " + allNames.size() + " • Page " + (page + 1) + "/" + pageCount));
        display.setItem(51, named(Items.BARRIER.getDefaultInstance(), "Random Kits cannot be deleted"));
        display.setItem(53, named(Items.ARROW.getDefaultInstance(), "Next page"));
        player.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
            new ChestMenu(MenuType.GENERIC_9x6, id, inventory, display, 6) {
                @Override public void clicked(int slotId, int button, ClickType clickType, Player clickedPlayer) {
                    if (slotId >= 0 && slotId < 54) {
                        if (slotId == 45 && page > 0) {
                            openRandomKitManager(player, server, page - 1);
                            return;
                        }
                        if (slotId == 53 && page + 1 < pageCount) {
                            openRandomKitManager(player, server, page + 1);
                            return;
                        }
                        int index = slotId - firstKitSlot;
                        if (index >= 0 && index < names.size()) {
                            String kitName = names.get(index);
                            JsonObject kit = KITS.get(kitName);
                            if (kit != null && isRandomKit(kit)) {
                                String current = kit.has("rarity") ? kit.get("rarity").getAsString() : "Basic";
                                List<String> tiers = new ArrayList<>(RANDOM_RARITY_WEIGHTS.keySet());
                                int next = (tiers.indexOf(current) + 1) % tiers.size();
                                kit.addProperty("rarity", tiers.get(next));
                                save(server);
                                player.sendSystemMessage(Component.literal("Set '" + kitName + "' to " + tiers.get(next) + ". Random Kits are locked and cannot be deleted."));
                            }
                            openRandomKitManager(player, server, page);
                        }
                        return;
                    }
                    super.clicked(slotId, button, clickType, clickedPlayer);
                }
            }, Component.literal("Ino Armoury — Random Kit Manager • Page " + (page + 1))));
        return Command.SINGLE_SUCCESS;
    }

    private int openRandomKitDeleteConfirm(ServerPlayer player, MinecraftServer server, String name, int returnPage) {
        SimpleContainer display = new SimpleContainer(27) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) { return false; }
            @Override public boolean canTakeItem(Container container, int slot, ItemStack stack) { return false; }
        };
        ItemStack black = named(Items.BLACK_STAINED_GLASS_PANE.getDefaultInstance(), " ");
        for (int i = 0; i < 27; i++) display.setItem(i, black.copy());
        display.setItem(4, named(Items.BARRIER.getDefaultInstance(), "DELETE RANDOM KIT?"));
        display.setItem(11, named(Items.RED_CONCRETE.getDefaultInstance(), "CONFIRM DELETE: " + name));
        display.setItem(15, named(Items.LIME_CONCRETE.getDefaultInstance(), "CANCEL"));
        player.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
            new ChestMenu(MenuType.GENERIC_9x3, id, inventory, display, 3) {
                @Override public void clicked(int slotId, int button, ClickType clickType, Player clickedPlayer) {
                    if (slotId == 11) {
                        JsonObject kit = KITS.get(name.toLowerCase(Locale.ROOT));
                        if (kit != null && isRandomKit(kit)) {
                            if (isProtected(kit)) {
                                player.sendSystemMessage(Component.literal("That Random Kit is protected. Use /kit unprotect " + name + " first."));
                            } else {
                                KITS.remove(name.toLowerCase(Locale.ROOT));
                                save(server);
                                player.sendSystemMessage(Component.literal("Deleted Random Kit '" + name + "'."));
                            }
                        }
                        openRandomKitManager(player, server, returnPage);
                        return;
                    }
                    if (slotId == 15) {
                        openRandomKitManager(player, server, returnPage);
                        return;
                    }
                    if (slotId >= 0 && slotId < 27) return;
                    super.clicked(slotId, button, clickType, clickedPlayer);
                }
            }, Component.literal("Confirm Random Kit deletion")));
        return Command.SINGLE_SUCCESS;
    }

    private int listRandomKits(ServerPlayer player) {
        List<String> names = KITS.entrySet().stream()
            .filter(entry -> isRandomKit(entry.getValue()))
            .map(Map.Entry::getKey)
            .toList();
        player.sendSystemMessage(Component.literal(names.isEmpty()
            ? "No random-pool kits yet. Create one with /kit random create <name>."
            : "Admin random-kit pool (" + names.size() + "): " + String.join(", ", names)));
        return Command.SINGLE_SUCCESS;
    }

    private int equipRandomKitToEveryone(ServerPlayer actor, MinecraftServer server) {
        List<ServerPlayer> onlinePlayers = new ArrayList<>(server.getPlayerList().getPlayers());
        if (onlinePlayers.isEmpty()) {
            actor.sendSystemMessage(Component.literal("There are no players online."));
            return 0;
        }
        int equipped = 0;
        for (ServerPlayer target : onlinePlayers) {
            // Call the normal random-kit flow separately for each player so
            // every player receives an independent random selection.
            if (equipRandomKit(target, server) == Command.SINGLE_SUCCESS) equipped++;
        }
        server.getPlayerList().broadcastSystemMessage(
            Component.literal(actor.getGameProfile().name() + " gave everyone a separately selected random kit!"),
            false
        );
        actor.sendSystemMessage(Component.literal("Random kits assigned to " + equipped + " of " + onlinePlayers.size() + " online players."));
        return equipped > 0 ? Command.SINGLE_SUCCESS : 0;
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


    private boolean isProtected(JsonObject kit) {
        // Hidden and Random collections are permanent parts of Ino Armoury.
        // The explicit flag also supports protecting ordinary user-created kits.
        return kit != null && (isHidden(kit) || isRandomKit(kit)
            || (kit.has("protected") && kit.get("protected").isJsonPrimitive()
                && kit.get("protected").getAsBoolean()));
    }

    private int setKitProtection(ServerPlayer player, MinecraftServer server, String name, boolean protect) {
        String key = name.toLowerCase(Locale.ROOT);
        JsonObject kit = KITS.get(key);
        if (kit == null) {
            player.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }
        if (!protect && (isHidden(kit) || isRandomKit(kit))) {
            player.sendSystemMessage(Component.literal("Hidden Kits and Random Kits are permanently protected and cannot be unprotected."));
            return 0;
        }
        kit.addProperty("protected", protect);
        save(server);
        player.sendSystemMessage(Component.literal(protect
            ? "Protected kit '" + name + "'. It cannot be deleted or overwritten until unprotected."
            : "Unprotected kit '" + name + "'. It can now be deleted or overwritten."));
        return Command.SINGLE_SUCCESS;
    }

    private boolean isRandomKit(JsonObject kit) {
        return kit != null && kit.has("random") && kit.get("random").isJsonPrimitive()
            && kit.get("random").getAsBoolean();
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
        String key = name.toLowerCase(Locale.ROOT);
        JsonObject existing = KITS.get(key);
        if (existing == null) {
            player.sendSystemMessage(Component.literal("That kit does not exist."));
            return 0;
        }
        if (isProtected(existing)) {
            player.sendSystemMessage(Component.literal("That kit is protected. Use /kit unprotect " + name + " first."));
            return 0;
        }
        KITS.remove(key);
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

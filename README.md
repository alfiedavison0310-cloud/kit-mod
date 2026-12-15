# Ino Armoury

A red-and-black Fabric mod for Minecraft 1.21.11 that gives players a polished kit library for simulator fights. The mod supports dedicated servers and single-player integrated worlds (confirmed by user testing).

## Player commands

- `/kit` — open the kit library.
- `/kit equip <name>` — equip a saved kit directly.
- `/kit random` — receive one kit randomly selected from the admin-created random pool.
- `/kit stats` — view the most-equipped kits.
- `/kit stats <name>` — view equip count for one kit.

## Admin commands

- `/kit create <name>` — open the kit creation GUI and save your current inventory, armour and offhand.
- `/kit delete <name>` — delete a kit.
- `/kit category <name> <category>` — set a kit category (PvP, Ranged, Tank, Special or Custom).
- `/kit hidden` — open the hidden-kit library.
- `/kit hidden create <name>` — create a kit that is only shown in the hidden library.
- `/kit random create <name>` — create a kit specifically for the random pool. Only admins can add kits to this pool.
- `/kit random list` — list kits in the random pool.\n- `/kit random rarity <name> <tier>` — assign Basic, Uncommon, Rare, Epic, Legendary or Divine rarity to a random kit.
- `/kit all <name>` — equip a kit to everyone online.

## GUI features

- Red-and-black kit library with pagination and categories.
- Kit previews showing inventory, armour and offhand without changing the player's inventory.
- Dedicated Equip and Back controls in the preview.
- Favourites using shift-click.
- Hidden kits in a separate admin-only library.
- Random kit button uses only kits created by admins for the random pool; ordinary saved kits are never selected.\n- Weighted rarity odds: Basic 50%, Uncommon 20%, Rare 15%, Epic 10%, Legendary 4.5%, Divine 0.5%. If a tier has no kits, its chance is redistributed proportionally across tiers that contain kits.\n- Legendary rewards are announced to everyone in gold; Divine rewards are announced to everyone in red.

## Data

Kit data is stored in the world save under `data/inoarmoury/`. Existing KitCraft data under `data/kitcraft/` is copied across automatically when the new data files do not already exist.

## Build

Use Java 21 and run `gradle build`. The JAR is created in `build/libs/`.

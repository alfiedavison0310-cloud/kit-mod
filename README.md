# KitCraft

A server-side Fabric mod for Minecraft 1.21.11. Operators can save their current inventory as named kits; players can browse and equip saved kits through clickable chat commands.

## Commands

- `/kits` — list available kits (click a kit to equip it)
- `/kits create <name>` — save your current inventory, including armour and offhand (operator)
- `/kits delete <name>` — delete a kit (operator)
- `/kits equip <name>` — equip a saved kit

## Build

Use Java 21 and run `gradle build`. The JAR is created in `build/libs/`.

The mod runs on the server; players do not need to install it client-side.
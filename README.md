# ShadowXFP

A virtual fake-player manager for Paper 26.x.

## Current implementation
- Persistent virtual-name registry (configurable).
- Admin commands to create, remove, join/leave (simulated), list and emit chat as a virtual name.
- Configurable randomized chat activity.
- Configurable simulated join/leave broadcasts.
- Optional fake-count addition to the server-list ping count.
- Tab header/footer showing real online count and virtual-record count.
- Reloadable YAML configuration.

## Important limitations
Virtual records are **not real Minecraft Player entities or network connections**. They do not appear as actual player rows in the TAB player list, cannot move/interact/teleport, do not affect Bukkit's internal online-player collection, and are not automatically assigned a LuckPerms group. TPA, DiscordSRV join/leave hooks, skin/profile packets, advancements, economy automation and locator-bar markers are not implemented in this initial build. Server-list ping count and tab footer are display-only simulations.

## Requirements
- Paper 26.1+
- Java 25

## Commands
- `/shadowxfp create <name>`
- `/shadowxfp remove <name>`
- `/shadowxfp join <name>`
- `/shadowxfp leave <name>`
- `/shadowxfp list`
- `/shadowxfp chat <name> <message>`
- `/shadowxfp reload`
- `/shadowxfp info`

Permission: `shadowxfp.admin` (default op).

## Build
Run `gradle clean build` with JDK 25. The JAR is generated in `build/libs/`. A GitHub Actions workflow is included to build and upload the JAR artifact on pushes to main.

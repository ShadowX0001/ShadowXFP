# ShadowXFP

Paper 26.x virtual fake-player system. It creates client-side virtual profiles and simulated activity only: no real Player entities, NPCs, or network logins are created.

## Compatibility
- Paper 26.1, 26.2 and 26.3 (compile API: 26.2; plugin api-version: 26.1)
- Java 25
- PacketEvents 2.14.0+ is required for TAB profiles and locator waypoint packets. PlaceholderAPI is optional and provides scoreboard placeholders.
- LuckPerms and DiscordSRV are optional integrations.

## Features in this build
- Persistent virtual profiles with deterministic UUIDs.
- PacketEvents TAB player-list rows with configurable display ping/name and optional skin texture value/signature.
- Header/footer with real online count and virtual profile count; virtual TAB rows are re-synchronized periodically to survive other plugins refreshing the tab list.
- Randomized fake-player ping values between configurable minimum and maximum.
- PlaceholderAPI placeholders: `%shadowxfp_online%`, `%shadowxfp_real_online%`, `%shadowxfp_fake_online%`, `%shadowxfp_fake_total%`.
- Server-list player count and hover sample include virtual profiles.
- Simulated create/join/remove/leave announcements and configurable random chat.
- Simulated advancement announcements and per-profile advancement counters.
- Virtual economy balances, periodic configurable deposits, manual balance/deposit/setbalance commands and economy leaderboard.
- LuckPerms member parent assignment to each virtual UUID when LuckPerms is installed.
- DiscordSRV channel notifications for simulated join/leave events when a channel ID is configured.
- TPA/TPAHere/call tab-completion suggestions and a configurable success response when the target is a virtual profile. This is intentionally simulated: no teleport can occur.
- Client-side locator waypoint markers at administrator-configured coordinates (26.1+ clients), using a stable string waypoint ID for static locations.
- Admin inventory GUI for viewing/removing virtual profiles.
- YAML settings for feature toggles, messages, activity intervals/chances, rank, ping, skin, locator and Discord channel.

## Commands
- /shadowxfp create <name> — create a saved profile (starts disconnected)
- /shadowxfp connect <name> or join <name> — show the profile in TAB and simulate join
- /shadowxfp disconnect <name> or leave <name> — hide it from TAB but keep the profile
- /shadowxfp remove <name> — permanently delete the profile
- /shadowxfp list
- /shadowxfp chat <name> <message>
- /shadowxfp gui
- /shadowxfp balance <name>
- /shadowxfp deposit <name> <amount>
- /shadowxfp setbalance <name> <amount>
- /shadowxfp top
- /shadowxfp advancement <name> <advancement-id>
- /shadowxfp skin <name> <texture-value> [signature]
- /shadowxfp locator <name> <x> <y> <z>
- /shadowxfp unlocator <name>
- /shadowxfp reload
- /shadowxfp info

Permission: shadowxfp.admin (default op).

## Important behavior
Virtual profiles are not Bukkit Player objects. They cannot physically move, interact, own real inventories, or be teleported. TPA is a simulated success response. Economy and advancement activity are ShadowXFP virtual statistics, not real Vault balances or genuine player advancement progress. Locator markers are fixed coordinates set by an admin, not live tracking of a moving entity.

## 1.1.5 integration notes

- Fake TAB rows use a native Paper player-info packet bridge; PacketEvents remains responsible for locator waypoint packets.
- DiscordSRV virtual join/leave notifications use DiscordSRV WebhookUtil so the message displays the fake player's name and skin avatar rather than the bot's plain-text identity.

## Build
The GitHub Actions workflow uses Temurin JDK 25 and Maven: mvn -B -U clean verify.

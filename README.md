# SimpleCombatLog

A small Paper 1.21.11 combat logging plugin. Damage between two players starts a combat timer for both of them. Logging out before it expires creates either a zombie carrying a copy of the player's equipment or a temporary obsidian box.

## Requirements and installation

- Paper 1.21.11
- Java 21

Build with `./gradlew build` on macOS or Linux, or `gradlew.bat build` on Windows. The JAR is written to `build/libs/CombatLog-1.0.0.jar`. Put that JAR in the server's `plugins` folder and restart the server. Edit `plugins/CombatLog/config.yml` while the server is stopped, then restart to apply changes. The Paper API is a compile-only dependency and is supplied by the server at runtime.

## How combat tagging works

An uncancelled damage event between players tags the attacker and victim for the configured number of seconds. Damage from a player's tameable pet is attributed to its owner. Only Survival and Adventure players are tagged. Each later hit refreshes both timers. A boss bar, chat messages, or both show the remaining time. Death and timer expiry clear the tag.

If a tagged player leaves, the chosen punishment runs at their logout location. Kicks can be exempted. The plugin skips punishment during a server shutdown and when the player is already dead. The message is broadcast after the punishment is created. There are no player commands or permissions in this version.

### ZOMBIFY

The plugin spawns a persistent zombie named after the player. It copies the player's armor and held items onto the zombie and stores the full inventory in `plugins/CombatLog/zombies.yml`. Zombie equipment has no natural drop chance. The saved inventory is the source of item drops and recovery, so armor and weapons are not duplicated through ordinary zombie drops.

If the zombie dies before the player returns, the saved inventory drops at the death location, except items with Curse of Vanishing. On the next join, the player is killed and their inventory is cleared. If the zombie survives, the player rejoins at its location with their saved inventory. The zombie's current equipment is copied back first, including durability changes and consumed totems. Relevant damage wears the zombie's armor, and its melee attacks wear its weapon. The zombie does not burn in daylight or transform into a drowned.

### BOXIN

The plugin creates a roughly 5×5×5 obsidian shell around the logout location, with air inside and a cobweb near the center. It saves original block data in `plugins/CombatLog/boxes.yml` and restores those blocks when the configured lifetime ends. Containers, other tile entities and unbreakable blocks are not overwritten. Box obsidian and cobweb can be mined, but their drops are suppressed. A chest placed inside is left alone during restoration. This mode creates a temporary obstacle and does not save or drop the logger's inventory.

## Configuration

| Setting | Default | Meaning |
| --- | --- | --- |
| `combat-seconds` | `30` | Length of a refreshed combat tag. Minimum is one second. |
| `display` | `BOSSBAR` | `BOSSBAR`, `CHAT`, or `BOTH`. Chat sends an entry message and ten-second reminders. |
| `punishment` | `ZOMBIFY` | `ZOMBIFY` or `BOXIN`. |
| `punish-kicks` | `false` | Whether a kicked player is punished while tagged. |
| `zombie-health` | `20` | Health assigned to a combat-log zombie, with a minimum of one. |
| `box-seconds` | `300` | Lifetime of a combat-log box before restoration. |

Unknown `display` values behave like `BOTH`. Unknown `punishment` values behave like `ZOMBIFY`. Use the listed values in configuration.

## Source guide

`CombatLogPlugin.java` owns the live combat tags.

| Method | Purpose |
| --- | --- |
| `onEnable` | Reads configuration, creates the punishment handlers, registers listeners and starts the five-tick timer task. |
| `onDisable` | Removes live tags and boss bars. |
| `onHit` | Resolves player or tameable-pet damage and refreshes both players' tags. |
| `canTag` | Restricts tagging to Survival and Adventure mode. |
| `tag` | Stores the expiry and shows the configured combat display. |
| `tick` | Expires tags and updates the timer display. |
| `chat` | Sends a colored Adventure chat message. |
| `untag` | Removes a tag, metadata and its boss bar. |
| `onDeath` | Clears a dead player's combat tag. |
| `onQuit` | Applies the configured logout punishment when an active tag qualifies. |

`Zombify.java` owns persistent zombie records and inventory recovery.

| Method | Purpose |
| --- | --- |
| `create` | Spawns the named zombie, copies equipment and stores the player's inventory and location. |
| `save` | Writes zombie records to `zombies.yml`. |
| `keyOf` | Confirms that an entity belongs to an active saved zombie record. |
| `onDeath` | Reconciles equipment, drops saved items and marks the record dead. |
| `onJoin` | Resolves a returning player's record and restores them or applies death. |
| `onUnload`, `onLoad` | Save an unloading zombie's state and remove settled zombie entities when chunks load. |
| `items`, `indexOf` | Decode the saved inventory and map equipment slots to inventory indices. |
| `sync`, `applyGear` | Copy zombie equipment into the saved record and then into a returning player's inventory. |
| `syncNextTick`, `wear` | Reconcile delayed equipment changes and apply durability loss. |
| `onHurt`, `onAttack` | Wear armor on relevant damage and weapons on zombie melee attacks. |
| `onTransform`, `onPortal` | Keep a tracked zombie from transforming or entering a portal. |

`BoxIn.java` owns saved box blocks and their expiry.

| Method | Purpose |
| --- | --- |
| `create` | Builds the box and records the replaced block data. |
| `claim` | Transfers an overlapping block's original state from an older box. |
| `expire` | Restores expired boxes, skipping newly placed tile entities. |
| `onBreak` | Suppresses drops from tracked box blocks. |
| `save` | Writes box records to `boxes.yml`. |

## Build and development

The project uses the Gradle Groovy DSL and the Paper 1.21.11 API. Run `./gradlew clean build` to compile and package it. The current source has no automated tests, so verify combat tagging, logout recovery and box restoration on a test server before deploying changes.


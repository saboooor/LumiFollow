# LumiFollow

LumiFollow is an independent Citizens movement plugin for BeautyQuests. Install
`build/libs/LumiFollow.jar` alongside Citizens and BeautyQuests, then restart.
It has no dependency on LumiDrugs. LumiDrugs does not bundle or link against LumiFollow.
Java 21 and a compatible Paper/Citizens server are required. The API currently compiles
against BeautyQuests 2.0; newer server versions require runtime verification.

Build LumiFollow with `./gradlew clean build`. The JAR is written to `build/libs/LumiFollow.jar`.

LumiDrugs is maintained separately at https://github.com/saboooor/LumiDrugs.
This plugin was extracted from that repository; existing quest configuration and Java API packages remain compatible.

## Following during a quest objective

Add a `lumi-follow` option to any regular stage in a BeautyQuests quest file:

```yaml
manager:
  branches:
    '0':
      stages:
        '0':
          stageType: lumidrugs-cartel-delivery
          options:
            lumi-follow:
              enabled: true
              npc-data: npc
              open-doors: true
              close-doors-delay-ticks: 0
              climbing: true
              max-climb-height: 6
              climb-timeout-ticks: 100
              teleport-recovery: true
              follow-teleports: true
              cross-world: false
              walk-speed: 1.15
              sprint-speed: 1.5
              stop-distance: 2.5
              range: 64
              teleport-sound: true
              mount-vehicles: false
      endingStages: {}
```

The stage type above is LumiDrugs' delivery objective; the option itself works with any
stage type. The objective supplies the spawned NPC's **entity UUID as a string** in its
BeautyQuests per-player stage data under `npc` (or the configured `npc-data` key).
For example, an objective provider calls:

```java
controller.updateObjective(quester, "npc", npc.getEntity().getUniqueId().toString());
```

LumiFollow resolves the entity across all Citizens registries, including temporary NPCs,
and follows the quest's individual player while that objective is active. Missing NPC data
waits without moving an NPC. NPC leases prevent two objectives from controlling the same
NPC. Ending/cancelling the objective, leaving the quest, unloading it, or disabling LumiFollow
releases pursuit. LumiFollow never completes the objective or creates/destroys the NPC.
The objective provider owns NPC creation, destruction and delivery progress.

If an NPC or quest-data update fails, only that player's movement pauses.
The session keeps its assigned NPC and retries on the next quest update.
LumiFollow logs the first failure in a sequence and reports new failures
after an update succeeds.

Options are disabled by default; quests without this option do not acquire movement.
Set `enabled: false` to disable it explicitly. Movement settings belong in the quest file,
not LumiDrugs' `cartel.yml`. Stop the server before editing quest files and restart afterward.
The delivery quest needs LumiFollow installed for movement; ordinary LumiDrugs features
and stationary buyers do not require it.

LumiDrugs adds this option to newly generated cartel quests. Its managed
`lumidrugs-cartel.yml` file is upgraded once when the option is absent, preserving other
settings and saving the original as `lumidrugs-cartel.yml.pre-follow.backup`. Custom quest
files are not migrated: add the option yourself. Legacy movement settings in `cartel.yml`
are ignored; copy any custom door/climb settings into the quest option.

## Standalone escort objectives

LumiFollow also registers the `lumi-follow` **stage type**, distinct from the option with
the same name. Configure `escorts.<profile>` in `plugins/LumiFollow/config.yml`, including
a persistent Citizens `npc-id` and destination. Then use:

```yaml
stageType: lumi-follow
profile: default
```

This objective escorts that NPC to the profile destination and completes when both the
player and NPC arrive and validation requirements pass. The follow option runs alongside
an objective; the escort stage is itself an objective. The default profile is an example
and must be configured for your server's NPC and world.

Escort profiles in `config.yml` also support:
- `npc-skin`: a Minecraft username (for example, `npc-skin: Notch`) or a section containing
  `name`, `texture`, and `signature` for a signed Citizens skin. Texture and signature are
  the base64 property values, not an image URL. Applies to player NPCs on startup and
  `/lumifollow reload`, including existing Citizens NPCs; new escort clones inherit the
  template's skin. Omit it or leave it blank to preserve the existing skin. Removing the
  setting does not restore an earlier skin. Username skins are fetched by Citizens.
- `on-end`: `STAY` (default), `RETURN_TO_START` (returns to the NPC's snapshot origin), or `RETURN_HOME` (returns to `home.world`, `home.x`, `home.y`, `home.z`).
- `clone-npc`: spawns a per-player temporary clone of the template NPC so multiple players can run the escort concurrently, destroying the clone when the stage ends.
- `fail-on-npc-death` and `death-branch`: fails the escort if the NPC dies or despawns mid-escort, either switching to `death-branch` (when `>= 0`) or cancelling the quest.
- `close-doors-delay-ticks`: automatically closes doors/gates opened by the NPC once it has moved past them.
- `mount-vehicles`: allows the NPC to board an available passenger seat when the player enters a boat, minecart, or mount.

## Commands

Player commands (no admin permission required):
- `/lumifollow dialog` (or `/lf dialog`): reopen the dialog for your currently active escort/follow NPC.
- `/lumifollow close`: close the current NPC dialog.

Admin commands (requires permission `lumifollow.admin`, default `op`):
- `/lumifollow status` (or `/lf status`) lists active sessions and leased NPCs by ID.
  Each NPC shows whether it is following, leading, waiting, stopped, or unavailable.
  For active targets it shows the distance in blocks, an offline indicator, or a world mismatch.
- `/lumifollow reload`: reload `config.yml` and refresh active escort stage profiles.
- `/lumifollow release <npc-id|all>`: release stuck NPC leases and stop active following.

## NPC Click Dialogs

LumiFollow opens Paper multi-action dialogs when a player clicks on an NPC. Dialogs can be configured:
- On any BeautyQuests `options.lumi-follow` stage option (`dialog: cartel-enforcer` or an inline `dialog:` section).
- On any `escorts.<profile>.dialog` in `plugins/LumiFollow/config.yml`.
- Under top-level `dialogs.<key>` in `plugins/LumiFollow/config.yml` (matched by preset name, `npc-<id>`, or Citizens NPC metadata `lumifollow-dialog` / `lumidrugs-cartel-role`).
- Programmatically via `service.dialog(npc, NpcDialog)`.

To share one dialog across quests, define it once under `dialogs.guide` in
`config.yml` and set `dialog: guide` in an escort profile or follow option.
Configured names take precedence over built-in presets. Use `/lf reload` to
refresh the definition. A missing name leaves an escort profile unconfigured.
A follow option keeps moving its NPC and can open the dialog once it is defined.

Built-in presets include `cartel-enforcer` and `cartel-buyer`, which provide the cartel NPC dialogs previously hosted in LumiDrugs. Placeholders such as `{player}`, `{npc}`, `{npc_id}`, and any per-quester BeautyQuests stage data key (such as `{drug}`, `{amount}`, `{delivered}`, `{remaining}`) are resolved automatically when the dialog opens.

### Choosing a standalone dialog

For a specific Citizens NPC, use its numeric ID in the dialog key. To share a
dialog across NPCs, set their Citizens metadata to the same dialog name.

```yaml
dialogs:
  npc-42:
    title: "Welcome, {player}"
    body: "{npc} can show you around."
    actions:
      - label: "View quests"
        command: "/quests"
  town-guide:
    title: "Town guide"
    actions:
      - label: "View rules"
        command: "/rules"
```

For example, a plugin can call `npc.data().setPersistent("lumifollow-dialog", "town-guide")`.
The metadata name takes priority over `npc-42`, then LumiFollow checks existing
`npc-id` and `npc-role` rules in configuration order. An unknown explicit name
or a denied permission stops the lookup. Clear the metadata to use ID or role
matching again. Active quest dialogs still take priority over standalone ones.

## Movement behavior

Citizens handles ordinary navigation. Following stops within 2.5 blocks, uses a range of
64 blocks, and refreshes paths every 10 ticks. Speed multipliers are 1.15 walking and 1.5
when the player sprints away. Bounded climbing assistance supports up to 6 blocks for
100 ticks by default. Door handling opens blocks directly; turn it off for NPCs that
should leave doors alone. This does not add block breaking or arbitrary parkour.

Escort settings are temporary. Each Citizens path receives its own movement settings,
so autosaves between path updates keep the NPC's usual navigation defaults. Stopping,
retargeting, or releasing an NPC restores its previous door and activation settings,
including whether they were persistent. Settings already saved by an older version
cannot be reconstructed automatically.

Recovery searches only loaded chunks, respects the world border and teleport cancellation,
and waits if no safe landing exists. Cross-world movement is disabled for the quest option
by default. A quest in that mode waits until the NPC and player share a world before
starting a path. With `cross-world` enabled, the NPC pauses its old path during a
world change and resumes once it reaches the player's world or the player returns.
Disabling `follow-teleports` skips teleport-event recovery; distance recovery
can still apply when `teleport-recovery` is enabled.

If a player teleports several times in one tick, LumiFollow handles the last
move once for each NPC following at that point. A stopped or replaced escort
ignores recovery queued for its earlier run. Reconnecting players can resume
the same route with their new player entity.

The Java movement API remains available for other plugin authors: create one `LumiFollow`
service per owning plugin, call `follow(npc, player, FollowOptions.defaults())`, then
`release(npc)` on cleanup and `close()` on shutdown. All calls must run on the server main
thread. This API does not depend on LumiDrugs.

## License

GPL-3.0; see `LICENSE`.

## NPC-led routes

Set `lead-player: true` in an escort profile to have the NPC navigate to its
configured destination. `max-player-distance: 10` pauses the NPC when the player
falls behind; `resume-player-distance: 7` resumes when the player catches up.
Both distances are in blocks; resume must be smaller than max. The NPC also waits
when the player is in another world. Lead mode never teleports to catch up with
the player or mounts their vehicle. Citizens handles route pathfinding and doors.
Both the player and NPC must reach the destination before the objective completes.
Existing profiles without `lead-player` retain follow behavior.

Reloading a changed lead destination, distance limit or movement mode stops
the previous path immediately. The same NPC stays assigned and uses the
new settings on the next quest update. A route changed during arrival must
meet its new completion conditions.

To tell players why a guide has stopped, set `messages.lead-waiting` and
`messages.lead-resumed` in `config.yml`. Each message is sent to the escorted
player once per change in waiting state. Use `{npc}` for the guide's name and
`{resume_distance}` for the distance in blocks. Both messages are optional.
Omit a key or leave it blank to keep that transition silent.

The Java API is `service.lead(npc, player, destination, options, 10, 7)`.

## Soliciting a player

Enable `soliciting: true` inside a stage's `options.lumi-follow` section. The
objective supplies the NPC entity UUID under `npc-data` as usual. LumiFollow
approaches the player, requires line of sight, and publishes a string under
`status-data` (default `solicitation`): `APPROACHING`, `READY`, or `TIMED_OUT`.
`solicitation-radius` defaults to 3.5 blocks and `approach-timeout-seconds` to 60.
Arrival is latched; subsequent distance changes do not restart the request. The
NPC keeps following after arrival, but stops on approach timeout. LumiFollow never
completes the objective, takes items, pays money, or applies penalties. The objective
provider consumes the status and owns those decisions. Each player has a separate
session; stage end, leaving, unloading, and disabling release its NPC lease.

LumiDrugs cartel delivery uses this protocol. Install updated builds of both
plugins; approach timing belongs in the quest option instead of `cartel.yml`.
Other plugins can also use the public `Solicitation` state machine with their own
`LumiFollow` movement service and session lifecycle.

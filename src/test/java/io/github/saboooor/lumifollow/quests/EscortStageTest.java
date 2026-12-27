package io.github.saboooor.lumifollow.quests;

import fr.skytasul.quests.api.players.PlayerQuester;
import fr.skytasul.quests.api.stages.StageController;
import io.github.saboooor.lumifollow.*;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EscortStageTest {
    LumiFollowPlugin plugin;
    StageController controller;
    PlayerQuester quester;
    Player player;
    NPC npc;
    NPC destinationNpc;
    EscortProfile profile;
    NpcLeases leases;
    @BeforeEach void setup() throws Exception {
        plugin = mock(LumiFollowPlugin.class);
        var stages = LumiFollowPlugin.class.getDeclaredField("stages");
        stages.setAccessible(true); stages.set(plugin, new HashSet<>());
        var field = LumiFollowPlugin.class.getDeclaredField("leases");
        field.setAccessible(true); leases = new NpcLeases(); field.set(plugin, leases);
        var homesField = LumiFollowPlugin.class.getDeclaredField("citizensHomes");
        homesField.setAccessible(true); homesField.set(plugin, new HashMap<>());
        when(plugin.citizensHome(any())).thenCallRealMethod();
        plugin.following = mock(LumiFollow.class);
        controller = mock(StageController.class, RETURNS_DEEP_STUBS);
        when(controller.getStageType().getOptionsRegistry().getCreators()).thenReturn(List.of());
        quester = mock(PlayerQuester.class);
        player = mock(Player.class);
        when(quester.getPlayer()).thenReturn(Optional.of(player));
        when(player.isOnline()).thenReturn(true);
        when(controller.hasStarted(quester)).thenReturn(true);
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Location playerLocation = mock(Location.class);
        when(playerLocation.getWorld()).thenReturn(world);
        when(playerLocation.getX()).thenReturn(0d);
        when(playerLocation.getY()).thenReturn(64d);
        when(playerLocation.getZ()).thenReturn(0d);
        when(player.getLocation()).thenReturn(playerLocation);
        profile = new EscortProfile(7, 12, 4, FollowOptions.defaults());
        when(plugin.profile("route")).thenReturn(profile);
        npc = mock(NPC.class);
        when(npc.getId()).thenReturn(7);
        when(npc.isSpawned()).thenReturn(true);
        Player npcEntity = mock(Player.class);
        Location npcLocation = mock(Location.class);
        when(npcLocation.getWorld()).thenReturn(world);
        when(npcLocation.getX()).thenReturn(10d);
        when(npcLocation.getY()).thenReturn(64d);
        when(npcLocation.getZ()).thenReturn(0d);
        when(npc.getEntity()).thenReturn(npcEntity);
        when(npcEntity.getLocation()).thenReturn(npcLocation);

        destinationNpc = mock(NPC.class);
        when(destinationNpc.getId()).thenReturn(12);
        when(destinationNpc.getName()).thenReturn("Contact");
        when(destinationNpc.isSpawned()).thenReturn(true);
        Player destEntity = mock(Player.class);
        Location destLocation = new Location(world, 10, 64, 0);
        when(destinationNpc.getEntity()).thenReturn(destEntity);
        when(destEntity.getLocation()).thenReturn(destLocation);
    }
    @Test void followsOnlyDuringStageAndCancellationReleasesNpc() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            verify(plugin.following).follow(npc, player, profile.options());
            verify(controller, never()).finishStage(any());
            when(controller.hasStarted(quester)).thenReturn(false);
            stage.tick();
            verify(plugin.following).release(npc);
            assertTrue(leases.acquire(npc, new Object()));
        }
    }
    @Test void completesOnlyWhenPlayerAndNpcArriveAtDestinationNpcAndReleasesBeforeAdvancing() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        Location destLocation = destinationNpc.getEntity().getLocation();
        when(player.getLocation()).thenReturn(destLocation);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            var order = inOrder(plugin.following, controller);
            order.verify(plugin.following).release(npc);
            order.verify(controller).finishStage(quester);
            stage.tick();
            verify(controller, times(1)).finishStage(quester);
        }
    }

    @Test void leadPlayerNavigatesTowardDestinationNpcLocation() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        var leadProfile = new EscortProfile(7, 12, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, false, false, -1, true, 10, 7, null);
        when(plugin.profile("route")).thenReturn(leadProfile);
        var leader = mock(FollowController.class);
        when(plugin.following.lead(eq(npc), eq(player), any(), eq(leadProfile.options()), eq(10d), eq(7d)))
                .thenReturn(leader);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            verify(plugin.following).lead(npc, player, destinationNpc.getEntity().getLocation(),
                    leadProfile.options(), 10, 7);
        }
    }

    @Test void destinationLossPausesTheEscortUntilTheNpcReturns() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        Location destination = destinationNpc.getEntity().getLocation();
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            Object owner = leases.owner(npc);
            assertNotNull(owner);

            when(destinationNpc.isSpawned()).thenReturn(false);
            when(destinationNpc.getStoredLocation()).thenReturn(destination);
            when(player.getLocation()).thenReturn(destination);
            stage.tick();
            verify(plugin).retryConfiguredNpcs();
            verify(plugin.following).stop(npc);
            verify(controller, never()).finishStage(quester);
            assertSame(owner, leases.owner(npc));

            when(destinationNpc.isSpawned()).thenReturn(true);
            stage.tick();
            verify(controller).finishStage(quester);
            assertNull(leases.owner(npc));
        }
    }

    @Test void busyNpcIsNeverStolenAndWaitingPlayerCanRetry() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        Object otherOwner = new Object();
        assertTrue(leases.acquire(npc, otherOwner));
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            verifyNoInteractions(plugin.following);
            stage.ended(quester);
            assertFalse(leases.acquire(npc, new Object()));
            assertTrue(leases.release(npc, otherOwner));
            stage.joined(player, quester);
            stage.tick();
            verify(plugin.following).follow(npc, player, profile.options());
            stage.left(player, quester);
            verify(plugin.following).release(npc);
        }
    }

    @Test void provisioningUsesTheSameDestinationAsTheProfileAndSkipsDisabledRoutes() {
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("escorts.disabled.npc-id", -1);
        config.set("escorts.disabled.destination-npc-id", 21);
        config.set("escorts.invalid.npc-id", 22);
        config.set("escorts.invalid.destination", 12.5);
        config.set("escorts.route.npc-id", 7);
        config.set("escorts.route.destination-npc-id", 12);
        config.set("escorts.route.destination.npc-id", 23);
        when(plugin.getConfig()).thenReturn(config);
        doCallRealMethod().when(plugin).ensureConfiguredNpcs();
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        var home = destinationNpc.getEntity().getLocation();
        when(destinationNpc.isSpawned()).thenReturn(false, true);
        when(destinationNpc.getStoredLocation()).thenReturn(home);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::hasImplementation).thenReturn(true);
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            plugin.ensureConfiguredNpcs();
            verify(registry).getById(7);
            verify(registry).getById(12);
            verifyNoMoreInteractions(registry);
            verify(npc, never()).getStoredLocation();
            verify(destinationNpc).spawn(home);
        }
    }

    @Test void unavailableEscortsShareOneRegistryScanPerTick() {
        var registry = mock(NPCRegistry.class);
        doCallRealMethod().when(plugin).retryConfiguredNpcs();
        try (var citizens = mockStatic(CitizensAPI.class); var bukkit = mockStatic(Bukkit.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            bukkit.when(Bukkit::getCurrentTick).thenReturn(10);
            var first = new EscortStage(controller, plugin, "route");
            var second = new EscortStage(controller, plugin, "route");
            first.started(quester);
            second.started(quester);
            first.tick();
            second.tick();
            verify(plugin).ensureConfiguredNpcs();
            bukkit.when(Bukkit::getCurrentTick).thenReturn(20);
            first.tick();
            second.tick();
            verify(plugin, times(2)).ensureConfiguredNpcs();
        }
    }

    @Test void resolvingLoadedProfilesDoesNotRescanAllConfiguredNpcs() {
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("escorts.guard.npc-id", 7);
        config.set("escorts.guard.destination.world", "world");
        config.set("escorts.guard.destination.x", 10);
        config.set("escorts.guard.destination.y", 64);
        config.set("escorts.guard.destination.z", 0);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.profile("guard")).thenCallRealMethod();
        for (int i = 0; i < 10; i++) assertEquals(7, plugin.profile("guard").npcId());
        verify(plugin, never()).ensureConfiguredNpcs();
        verify(plugin, never()).reloadConfig();
    }

    @Test void missingProfileDoesNotBreakQuestLoadingAndStageWaits() {
        when(plugin.profile("missing")).thenThrow(new IllegalArgumentException("Unknown LumiFollow escort profile 'missing'"));
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        var stage = assertDoesNotThrow(() -> new EscortStage(controller, plugin, "missing"));
        assertNull(stage.profile());
        stage.started(quester);
        stage.tick();
        stage.tick();
        verify(player, times(1)).sendMessage(contains("missing"));
        verifyNoInteractions(plugin.following);
        verify(controller, never()).finishStage(any());
    }

    @Test void missingProfileOnReloadReleasesNpcAndResumesWhenRestored() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        when(plugin.profile("route")).thenReturn(profile)
                .thenThrow(new IllegalArgumentException("Missing route")).thenReturn(profile);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            assertFalse(stage.reloadProfile());
            assertNull(leases.owner(npc));
            verify(plugin.following).release(npc);
            stage.tick();
            verify(plugin.following).follow(npc, player, profile.options());
            assertTrue(stage.reloadProfile());
            stage.tick();
            verify(plugin.following, times(2)).follow(npc, player, profile.options());
        }
    }

    @Test void changedMovementOptionsReplaceControllerWithoutLosingLeaseOrOrigin() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        Location origin = new Location(mock(World.class), 2, 64, 0);
        when(npc.getEntity().getLocation().clone()).thenReturn(origin);
        var updated = new EscortProfile(7, "world", 10, 64, 0, 4, profile.options().withDoors(false),
                EscortProfile.EndPolicy.RETURN_TO_START, false, false, -1);
        when(plugin.profile("route")).thenReturn(profile, profile, updated);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            Object lease = leases.owner(npc);
            assertTrue(stage.reloadProfile());
            verify(plugin.following, never()).release(npc);
            assertTrue(stage.reloadProfile());
            verify(plugin.following).release(npc);
            assertSame(lease, leases.owner(npc));
            stage.tick();
            verify(plugin.following).follow(npc, player, updated.options());
            stage.ended(quester);
            verify(npc).teleport(eq(origin), any());
        }
    }

    @Test void oneInvalidProfileDoesNotPreventOtherStagesFromReloading() {
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("escorts.invalid.npc-id", 4);
        config.set("escorts.valid.npc-id", 7);
        config.set("escorts.valid.destination.world", "world");
        config.set("escorts.valid.destination.x", 10);
        config.set("escorts.valid.destination.y", 64);
        config.set("escorts.valid.destination.z", 0);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        when(plugin.reloadPluginConfig()).thenCallRealMethod();
        var active = mock(EscortStage.class);
        plugin.stages.add(active);
        assertEquals(1, plugin.reloadPluginConfig());
        verify(active).reloadProfile();
        verify(plugin.getLogger()).warning(contains("invalid"));
    }

    @Test void returnHomeTeleportsNpcBackToCitizensPositionOnRelease() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        Location citizensOrigin = mock(Location.class);
        World world = npc.getEntity().getLocation().getWorld();
        when(citizensOrigin.getWorld()).thenReturn(world);
        when(citizensOrigin.clone()).thenReturn(citizensOrigin);
        when(npc.getEntity().getLocation().clone()).thenReturn(citizensOrigin);
        var returnProfile = new EscortProfile(7, 12, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.RETURN_HOME, false, false, -1, false, 10, 7, null);
        when(plugin.profile("route")).thenReturn(returnProfile);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            stage.ended(quester);
            verify(npc).teleport(eq(citizensOrigin), eq(org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN));
        }
    }

    @Test void cloneNpcModeSpawnsPerPlayerCloneAtCitizensPositionAndDestroysItOnEnd() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        NPC cloned = mock(NPC.class);
        var entity = npc.getEntity();
        var home = new Location(entity.getLocation().getWorld(), 1, 64, 0);
        when(entity.getLocation().clone()).thenReturn(home);
        when(npc.clone()).thenReturn(cloned);
        when(cloned.isSpawned()).thenReturn(false, true);
        when(cloned.spawn(home)).thenReturn(true);
        when(cloned.getEntity()).thenReturn(entity);
        var cloneProfile = new EscortProfile(7, 12, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, true, false, -1, false, 10, 7, null);
        when(plugin.profile("route")).thenReturn(cloneProfile);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            verify(cloned).spawn(home);
            verify(plugin.following).follow(cloned, player, cloneProfile.options());
            stage.ended(quester);
            verify(plugin.following).release(cloned);
            verify(cloned).destroy();
        }
    }

    private EscortStage cloneStage() {
        var cloneProfile = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, true, false, -1, false, 10, 7, NpcDialog.cartelEnforcer());
        when(plugin.profile("route")).thenReturn(cloneProfile);
        var stage = new EscortStage(controller, plugin, "route");
        stage.started(quester);
        return stage;
    }

    @Test void adminReleaseBeforeStageEndStillDestroysTheTemporaryClone() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        NPC clone = mock(NPC.class);
        when(npc.clone()).thenReturn(clone);
        when(clone.isSpawned()).thenReturn(true);
        var entity = npc.getEntity();
        when(clone.getEntity()).thenReturn(entity);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = cloneStage();
            stage.tick();
            assertTrue(leases.forceRelease(clone));
            stage.ended(quester);
            verify(clone).destroy();
            verify(npc, never()).destroy();
        }
    }

    @Test void clicksNeverCreateUnownedClonesWhileWaitingForFirstTick() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = cloneStage();
            assertFalse(stage.handleClick(player, npc));
            verify(npc, never()).clone();
        }
    }

    @Test void failedSpawnDestroysCloneAndNextTickCanRetry() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        NPC failed = mock(NPC.class), retry = mock(NPC.class);
        when(npc.clone()).thenReturn(failed, retry);
        when(npc.getEntity().getLocation().clone()).thenReturn(new Location(mock(World.class), 0, 64, 0));
        when(retry.isSpawned()).thenReturn(true);
        var entity = npc.getEntity();
        when(retry.getEntity()).thenReturn(entity);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = cloneStage();
            stage.tick();
            verify(failed).spawn(any(Location.class));
            verify(failed).destroy();
            assertTrue(leases.snapshot().isEmpty());
            stage.tick();
            verify(plugin.following).follow(eq(retry), eq(player), any());
            stage.ended(quester);
            verify(retry).destroy();
            verify(npc, never()).destroy();
        }
    }

    @Test void endingDuringCloneCreationCannotOrphanAnNpc() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        NPC clone = mock(NPC.class);
        when(clone.isSpawned()).thenReturn(true);
        var entity = npc.getEntity();
        when(clone.getEntity()).thenReturn(entity);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = cloneStage();
            when(npc.clone()).thenAnswer(call -> {
                stage.ended(quester);
                return clone;
            });
            stage.tick();
            verify(clone).destroy();
            assertTrue(leases.snapshot().isEmpty());
            verifyNoInteractions(plugin.following);
        }
    }

    @Test void npcDeathFailsObjectiveAndCancelsOrBranchesQuest() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        var deathProfile = new EscortProfile(7, 12, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, false, true, -1, false, 10, 7, null);
        when(plugin.profile("route")).thenReturn(deathProfile);
        fr.skytasul.quests.api.quests.Quest quest = mock(fr.skytasul.quests.api.quests.Quest.class);
        when(controller.getBranch().getQuest()).thenReturn(quest);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            when(((Player) npc.getEntity()).isDead()).thenReturn(true);
            stage.tick();
            verify(plugin.following).release(npc);
            verify(quest).cancelQuester(quester);
        }
    }

    @Test void leadMessagesAreOptInAndSentOncePerTransition() {
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        when(plugin.getConfig()).thenReturn(config);
        var route = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, false, false, -1, true, 10, 7);
        when(plugin.profile("route")).thenReturn(route);
        when(npc.getName()).thenReturn("Guide");
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        var leader = mock(FollowController.class);
        when(leader.isLeading()).thenReturn(true);
        when(plugin.following.lead(eq(npc), eq(player), any(), eq(route.options()), eq(10d), eq(7d)))
                .thenReturn(leader);
        World world = player.getLocation().getWorld();
        try (var citizens = mockStatic(CitizensAPI.class); var bukkit = mockStatic(Bukkit.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            when(leader.isWaiting()).thenReturn(true, false);
            stage.tick();
            stage.tick();
            verify(player, never()).sendMessage(anyString());

            config.set("messages.lead-waiting", "{npc} needs you within {resume_distance} blocks.");
            config.set("messages.lead-resumed", "Follow {npc}.");
            when(leader.isWaiting()).thenReturn(false, true, true, false, false);
            for (int i = 0; i < 5; i++) stage.tick();
            verify(player).sendMessage("Guide needs you within 7.0 blocks.");
            verify(player).sendMessage("Follow Guide.");
            verify(player, times(2)).sendMessage(anyString());
        }
    }

    @Test void clickingEscortedNpcOpensConfiguredProfileDialog() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        when(registry.getById(12)).thenReturn(destinationNpc);
        when(npc.getName()).thenReturn("Merchant");
        when(npc.getId()).thenReturn(7);
        when(player.getName()).thenReturn("Sab");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        Player npcEntity = (Player) npc.getEntity();
        World world = player.getLocation().getWorld();
        when(player.getWorld()).thenReturn(world);
        when(npcEntity.isValid()).thenReturn(true);
        when(npcEntity.getWorld()).thenReturn(world);
        when(npcEntity.hasLineOfSight(player)).thenReturn(true);
        when(player.getLocation().distanceSquared(npcEntity.getLocation())).thenReturn(4.0);
        NpcDialog dialog = new NpcDialog(
                "Escorting {npc}",
                "Stay close, {player}! Taking you to {destination} at {x}, {y}, {z}.",
                List.of(new NpcDialog.Button("Info", "/lumifollow close")),
                new NpcDialog.Button("Close", "/lumifollow close", NpcDialog.Icon.CLOSE, "Close"),
                1,
                true
        );
        var dialogProfile = new EscortProfile(7, 12, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, false, false, -1, false, 6.0, 2.5, dialog);
        when(plugin.profile("route")).thenReturn(dialogProfile);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            assertTrue(stage.handleClick(player, npc));
            var captor = org.mockito.ArgumentCaptor.forClass(NpcDialog.class);
            verify(plugin).showDialog(eq(player), captor.capture());
            assertEquals("Escorting Merchant", captor.getValue().title());
            assertEquals("Stay close, Sab! Taking you to Contact at 10.0, 64.0, 0.0.", captor.getValue().body());
        }
    }
}

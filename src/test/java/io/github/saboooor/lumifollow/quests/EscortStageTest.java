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
    EscortProfile profile;
    NpcLeases leases;
    @BeforeEach void setup() throws Exception {
        plugin = mock(LumiFollowPlugin.class);
        var stages = LumiFollowPlugin.class.getDeclaredField("stages");
        stages.setAccessible(true); stages.set(plugin, new HashSet<>());
        var field = LumiFollowPlugin.class.getDeclaredField("leases");
        field.setAccessible(true); leases = new NpcLeases(); field.set(plugin, leases);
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
        profile = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults());
        when(plugin.profile("route")).thenReturn(profile);
        npc = mock(NPC.class);
        when(npc.isSpawned()).thenReturn(true);
        Player npcEntity = mock(Player.class);
        when(npcEntity.isValid()).thenReturn(true);
        Location npcLocation = mock(Location.class);
        when(npcLocation.getWorld()).thenReturn(world);
        when(npcLocation.getX()).thenReturn(10d);
        when(npcLocation.getY()).thenReturn(64d);
        when(npcLocation.getZ()).thenReturn(0d);
        when(npc.getEntity()).thenReturn(npcEntity);
        when(npcEntity.getLocation()).thenReturn(npcLocation);
    }
    private org.mockito.MockedStatic<CitizensAPI> registryWithGuide() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        var citizens = mockStatic(CitizensAPI.class);
        citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
        return citizens;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"end", "restart", "release", "reassign", "inactive"})
    void navigationCallbacksCannotFinishACancelledOrReplacedEscort(String action) {
        Location arrival = npcEntityLocation();
        when(player.getLocation()).thenReturn(arrival);
        Object otherOwner = new Object();
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            when(plugin.following.follow(npc, player, profile.options())).thenAnswer(call -> {
                switch (action) {
                    case "end" -> stage.ended(quester);
                    case "restart" -> { stage.ended(quester); stage.started(quester); }
                    case "release" -> leases.forceRelease(npc);
                    case "reassign" -> { leases.forceRelease(npc); assertTrue(leases.acquire(npc, otherOwner)); }
                    case "inactive" -> when(controller.hasStarted(quester)).thenReturn(false);
                }
                return null;
            }).thenReturn(null);
            stage.tick();
            verify(controller, never()).finishStage(quester);
            if (action.equals("reassign")) {
                assertSame(otherOwner, leases.owner(npc));
                assertTrue(leases.release(npc, otherOwner));
            }
            stage.tick();
            boolean retried = !action.equals("end") && !action.equals("inactive");
            verify(controller, times(retried ? 1 : 0)).finishStage(quester);
            assertEquals(0, stage.activeSessionCount());
            assertNull(leases.owner(npc));
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void unloadingOrRestartingWhileReleasingAtArrivalPreventsStaleCompletion(boolean unload) {
        Location arrival = npcEntityLocation();
        when(player.getLocation()).thenReturn(arrival);
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            doAnswer(call -> {
                if (unload) stage.unload();
                else stage.started(quester);
                return null;
            }).doNothing().when(plugin.following).release(npc);
            stage.tick();
            verify(controller, never()).finishStage(quester);
            assertEquals(unload ? 0 : 1, stage.activeSessionCount());
            stage.tick();
            verify(controller, times(unload ? 0 : 1)).finishStage(quester);
            assertEquals(0, stage.activeSessionCount());
        }
    }

    @Test void anNpcClaimedDuringReleaseIsNotTeleportedAwayFromItsNextOwner() {
        var origin = new Location(mock(World.class), 1, 64, 0);
        when(npcEntityLocation().clone()).thenReturn(origin);
        when(plugin.profile("route")).thenReturn(new EscortProfile(7, "world", 10, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.RETURN_TO_START, null, false, false, -1));
        var otherOwner = new Object();
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            doAnswer(call -> { assertTrue(leases.acquire(npc, otherOwner)); return null; })
                    .when(plugin.following).release(npc);
            stage.ended(quester);
            assertSame(otherOwner, leases.owner(npc));
            verify(npc, never()).teleport(any(), any());
        }
    }

    @Test void losingTheLeaseStopsOldDialogDispatchAndDeathHandling() {
        var route = new EscortProfile(7, "world", 10, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.STAY, null, false, true, -1, false, 10, 7, NpcDialog.cartelEnforcer());
        when(plugin.profile("route")).thenReturn(route);
        var entity = (Player) npc.getEntity();
        var world = player.getLocation().getWorld();
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(world);
        when(entity.isValid()).thenReturn(true);
        when(entity.getWorld()).thenReturn(world);
        when(entity.hasLineOfSight(player)).thenReturn(true);
        var quest = controller.getBranch().getQuest();
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            assertTrue(stage.openDialog(player));
            assertTrue(leases.forceRelease(npc));
            var otherOwner = new Object();
            assertTrue(leases.acquire(npc, otherOwner));
            assertAll(
                    () -> assertFalse(stage.handleClick(player, npc)),
                    () -> assertFalse(stage.handleClick(mock(Player.class), npc)),
                    () -> assertFalse(stage.openDialog(player)),
                    () -> {
                        when(entity.isDead()).thenReturn(true);
                        stage.tick();
                        verify(quest, never()).cancelQuester(quester);
                        assertEquals(1, stage.activeSessionCount());
                    });
            assertSame(otherOwner, leases.owner(npc));
            verify(plugin, times(1)).showDialog(eq(player), any());
        }
    }

    @Test void despawnDuringNavigationCannotCompleteOrAbortOtherEscorts() {
        var route = new EscortProfile(7, "world", 10, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.STAY, null, false, true, -1);
        when(plugin.profile("route")).thenReturn(route);
        var quest = controller.getBranch().getQuest();
        var arrival = npcEntityLocation();
        when(player.getLocation()).thenReturn(arrival);
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            when(plugin.following.follow(npc, player, profile.options())).thenAnswer(call -> {
                when(npc.isSpawned()).thenReturn(false);
                when(npc.getEntity()).thenReturn(null);
                return null;
            });
            stage.tick();
            stage.tick();
            verify(quest).cancelQuester(quester);
            verify(controller, never()).finishStage(quester);
            assertNull(leases.owner(npc));
        }
    }

    @Test void profileChangeWhileCloningCannotAttachAnOldCloneToTheNewRoute() {
        var clone = mock(NPC.class);
        when(clone.isSpawned()).thenReturn(true);
        var body = npc.getEntity();
        when(clone.getEntity()).thenReturn(body);
        try (var citizens = registryWithGuide()) {
            var stage = cloneStage();
            when(plugin.profile("route")).thenReturn(profile);
            when(npc.clone()).thenAnswer(call -> { assertTrue(stage.reloadProfile()); return clone; });
            stage.tick();
            verify(clone).destroy();
            verifyNoInteractions(plugin.following);
            assertTrue(leases.snapshot().isEmpty());
            stage.tick();
            verify(plugin.following).follow(npc, player, profile.options());
        }
    }

    @Test void endingDuringLeadSetupCannotSendAStaleWaitingMessage() {
        var route = new EscortProfile(7, "world", 10, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.STAY, null, false, false, -1, true, 10, 7);
        when(plugin.profile("route")).thenReturn(route);
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("messages.lead-waiting", "Catch up with {npc}.");
        when(plugin.getConfig()).thenReturn(config);
        var leader = mock(FollowController.class);
        when(leader.isLeading()).thenReturn(true);
        when(leader.isWaiting()).thenReturn(true);
        World world = player.getLocation().getWorld();
        try (var citizens = registryWithGuide(); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            when(plugin.following.lead(eq(npc), eq(player), any(), eq(route.options()), eq(10d), eq(7d)))
                    .thenAnswer(call -> { stage.ended(quester); return leader; });
            stage.tick();
            verify(player, never()).sendMessage(anyString());
            assertNull(leases.owner(npc));
        }
    }

    @Test void aFreshLeaseAfterAdminReleaseUsesTheNewOrigin() {
        when(npc.getId()).thenReturn(7);
        when(plugin.releaseNpcLease(7)).thenCallRealMethod();
        var world = player.getLocation().getWorld();
        var first = new Location(world, 1, 64, 0);
        var next = new Location(world, 20, 64, 0);
        when(npcEntityLocation().clone()).thenReturn(first, next);
        when(plugin.profile("route")).thenReturn(new EscortProfile(7, "world", 10, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.RETURN_TO_START, null, false, false, -1));
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            assertTrue(plugin.releaseNpcLease(7));
            stage.tick();
            stage.ended(quester);
            verify(npc).teleport(eq(next), any());
            verify(npc, never()).teleport(eq(first), any());
        }
    }

    @Test void aDeathCallbackCannotCancelTheReplacementEscort() {
        when(plugin.profile("route")).thenReturn(new EscortProfile(7, "world", 10, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.STAY, null, false, true, -1));
        var quest = controller.getBranch().getQuest();
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            when(npc.isSpawned()).thenReturn(false);
            doAnswer(call -> { stage.started(quester); return null; }).when(plugin.following).release(npc);
            stage.tick();
            verify(quest, never()).cancelQuester(quester);
            assertEquals(1, stage.activeSessionCount());
            assertNull(leases.owner(npc));
        }
    }

    @Test void oneBrokenNavigatorDoesNotStopOtherQuestersOrDestroyTheirClones() {
        when(plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        var other = mock(PlayerQuester.class);
        var otherPlayer = mock(Player.class);
        when(other.getPlayer()).thenReturn(Optional.of(otherPlayer));
        when(otherPlayer.isOnline()).thenReturn(true);
        var start = player.getLocation();
        when(otherPlayer.getLocation()).thenReturn(start);
        when(controller.hasStarted(other)).thenReturn(true);
        var first = mock(NPC.class);
        var second = mock(NPC.class);
        var body = npc.getEntity();
        for (var clone : List.of(first, second)) {
            when(clone.isSpawned()).thenReturn(true);
            when(clone.getEntity()).thenReturn(body);
        }
        when(npc.clone()).thenReturn(first, second);
        var failure = new IllegalStateException("navigator unavailable");
        when(plugin.following.follow(eq(first), any(), any())).thenThrow(failure).thenThrow(failure).thenReturn(null);
        try (var citizens = registryWithGuide()) {
            var stage = cloneStage();
            stage.started(other);
            stage.tick();
            stage.tick();
            stage.tick();
            verify(plugin.following, times(3)).follow(eq(second), any(), any());
            verify(plugin.following, times(3)).follow(eq(first), any(), any());
            verify(plugin.getLogger()).log(any(), anyString(), same(failure));
            assertEquals(2, stage.activeSessionCount());
            assertEquals(2, leases.snapshot().size());
            verify(plugin.following, never()).release(second);
            stage.stopAll();
            verify(first).destroy();
            verify(second).destroy();
            assertTrue(leases.snapshot().isEmpty());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"none", "navigator", "destroy"})
    void stoppingSeveralClonesSurvivesNestedStageEndEvents(String failurePoint) {
        var failure = new IllegalStateException("Citizens cleanup failed");
        when(plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        var other = mock(PlayerQuester.class);
        var secondPlayer = mock(Player.class);
        when(other.getPlayer()).thenReturn(Optional.of(secondPlayer));
        when(secondPlayer.isOnline()).thenReturn(true);
        var location = player.getLocation();
        when(secondPlayer.getLocation()).thenReturn(location);
        when(controller.hasStarted(other)).thenReturn(true);
        var first = mock(NPC.class);
        var second = mock(NPC.class);
        var body = npc.getEntity();
        for (var clone : List.of(first, second)) {
            when(clone.isSpawned()).thenReturn(true);
            when(clone.getEntity()).thenReturn(body);
        }
        when(npc.clone()).thenReturn(first, second);
        try (var citizens = registryWithGuide()) {
            var stage = cloneStage();
            stage.started(other);
            stage.tick();
            assertEquals(2, leases.snapshot().size());
            if (failurePoint.equals("destroy")) doThrow(failure).when(first).destroy();
            doAnswer(call -> {
                stage.ended(quester);
                stage.ended(other);
                if (failurePoint.equals("navigator") && call.getArgument(0) == first) throw failure;
                return null;
            })
                    .when(plugin.following).release(any(NPC.class));
            stage.stopAll();
            assertEquals(0, stage.activeSessionCount());
            assertTrue(leases.snapshot().isEmpty());
            verify(first).destroy();
            verify(second).destroy();
            verify(npc, never()).destroy();
            if (!failurePoint.equals("none")) verify(plugin.getLogger()).log(any(), anyString(), same(failure));
        }
    }

    @Test void becomingUnconfiguredDuringSpawnRetryWaitsForTheNextProfile() {
        when(npc.isSpawned()).thenReturn(false);
        when(plugin.profile("route")).thenReturn(profile)
                .thenThrow(new IllegalArgumentException("Missing route")).thenReturn(profile);
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            doAnswer(call -> { assertFalse(stage.reloadProfile()); return null; }).when(plugin).retryConfiguredNpcs();
            stage.tick();
            verifyNoInteractions(plugin.following);
            assertTrue(leases.snapshot().isEmpty());
            when(npc.isSpawned()).thenReturn(true);
            assertTrue(stage.reloadProfile());
            stage.tick();
            verify(plugin.following).follow(npc, player, profile.options());
        }
    }

    @Test void anInvalidEntityAtTheDestinationCannotCompleteTheEscort() {
        var arrival = npcEntityLocation();
        when(player.getLocation()).thenReturn(arrival);
        when(npc.getEntity().isValid()).thenReturn(false);
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            verify(controller, never()).finishStage(quester);
            when(npc.getEntity().isValid()).thenReturn(true);
            stage.tick();
            verify(controller).finishStage(quester);
        }
    }

    @Test void followsOnlyDuringStageAndCancellationReleasesNpc() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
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
    @Test void completesOnlyWhenPlayerAndNpcArriveAndReleasesBeforeAdvancing() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        Location npcLocation = npcEntityLocation();
        when(player.getLocation()).thenReturn(npcLocation);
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

    private Location npcEntityLocation() {
        return npc.getEntity().getLocation();
    }

    @Test void busyNpcIsNeverStolenAndWaitingPlayerCanRetry() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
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
        Location origin = new Location(mock(World.class), 2, 64, 0);
        when(npcEntityLocation().clone()).thenReturn(origin);
        var updated = new EscortProfile(7, "world", 10, 64, 0, 4, profile.options().withDoors(false),
                EscortProfile.EndPolicy.RETURN_TO_START, null, false, false, -1);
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

    @Test void changingDestinationWhileReleasingAtArrivalCannotCompleteTheOldRoute() {
        Location arrival = npcEntityLocation();
        when(player.getLocation()).thenReturn(arrival);
        var updated = new EscortProfile(7, "world", 100, 64, 0, 4, profile.options());
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            doAnswer(call -> {
                when(plugin.profile("route")).thenReturn(updated);
                stage.reloadProfile();
                return null;
            }).doNothing().when(plugin.following).release(npc);
            stage.tick();
            verify(controller, never()).finishStage(quester);
            assertEquals(1, stage.activeSessionCount());
            stage.tick();
            assertNotNull(leases.owner(npc));
            verify(controller, never()).finishStage(quester);
            when(arrival.getX()).thenReturn(100d);
            stage.tick();
            verify(controller).finishStage(quester);
            assertNull(leases.owner(npc));
        }
    }

    @Test void reloadingDuringDeathCleanupCannotFailTheReplacementRoute() {
        var previous = new EscortProfile(7, "world", 10, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.STAY, null, false, true, -1);
        when(plugin.profile("route")).thenReturn(previous, profile);
        var quest = controller.getBranch().getQuest();
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            when(npc.isSpawned()).thenReturn(false);
            doAnswer(call -> {
                stage.reloadProfile();
                return null;
            }).when(plugin.following).release(npc);
            stage.tick();
            verify(quest, never()).cancelQuester(quester);
            assertEquals(1, stage.activeSessionCount());
            when(npc.isSpawned()).thenReturn(true);
            stage.tick();
            assertNotNull(leases.owner(npc));
        }
    }

    @Test void nestedReloadKeepsTheMostRecentProfile() {
        var firstEdit = new EscortProfile(7, "world", 20, 64, 0, 4, profile.options().withDoors(false));
        var lastEdit = new EscortProfile(7, "world", 100, 64, 0, 4, profile.options());
        when(plugin.profile("route")).thenReturn(profile, firstEdit, lastEdit);
        try (var citizens = registryWithGuide()) {
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            doAnswer(call -> {
                stage.reloadProfile();
                return null;
            }).doNothing().when(plugin.following).release(npc);
            stage.reloadProfile();
            assertSame(lastEdit, stage.profile());
            stage.tick();
            verify(plugin.following, times(2)).follow(npc, player, lastEdit.options());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"destination", "mode", "distance"})
    void changingAnActiveLeadStopsThePreviousPathImmediatelyWithoutLosingTheNpc(String edit) {
        var original = new EscortProfile(7, "world", 25, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.STAY, null, false, false, -1, true, 10, 7);
        var updated = new EscortProfile(7, "world", edit.equals("destination") ? 40 : 25, 64, 0, 4, profile.options(),
                EscortProfile.EndPolicy.STAY, null, false, false, -1, !edit.equals("mode"),
                edit.equals("distance") ? 14 : 10, 7);
        when(plugin.profile("route")).thenReturn(original, updated);
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("messages.lead-resumed", "Keep walking.");
        when(plugin.getConfig()).thenReturn(config);
        var leader = mock(FollowController.class);
        when(leader.isLeading()).thenReturn(true);
        when(leader.isWaiting()).thenReturn(true, false);
        when(plugin.following.lead(eq(npc), eq(player), any(), any(), anyDouble(), anyDouble())).thenReturn(leader);
        World world = player.getLocation().getWorld();
        try (var citizens = registryWithGuide(); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            Object owner = leases.owner(npc);
            assertNotNull(owner);
            stage.reloadProfile();
            verify(plugin.following).stop(npc);
            assertSame(owner, leases.owner(npc));
            stage.tick();
            if (updated.leadPlayer()) {
                verify(plugin.following).lead(npc, player, new Location(world, updated.x(), 64, 0),
                        updated.options(), updated.maxPlayerDistance(), updated.resumePlayerDistance());
            } else verify(plugin.following).follow(npc, player, updated.options());
            verify(player, never()).sendMessage("Keep walking.");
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

    @Test void returnToStartPolicyTeleportsNpcBackToSnapshotOriginOnRelease() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        Location startClone = mock(Location.class);
        World world = npc.getEntity().getLocation().getWorld();
        when(startClone.getWorld()).thenReturn(world);
        when(npc.getEntity().getLocation().clone()).thenReturn(startClone);
        var returnProfile = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.RETURN_TO_START, null, false, false, -1);
        when(plugin.profile("route")).thenReturn(returnProfile);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            stage.ended(quester);
            verify(npc).teleport(eq(startClone), eq(org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN));
        }
    }

    @Test void cloneNpcModeSpawnsPerPlayerCloneAndDestroysItOnEnd() {
        var registry = mock(NPCRegistry.class);
        when(registry.getById(7)).thenReturn(npc);
        NPC cloned = mock(NPC.class);
        var entity = npc.getEntity();
        when(npc.clone()).thenReturn(cloned);
        when(cloned.isSpawned()).thenReturn(true);
        when(cloned.getEntity()).thenReturn(entity);
        var cloneProfile = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, null, true, false, -1);
        when(plugin.profile("route")).thenReturn(cloneProfile);
        try (var citizens = mockStatic(CitizensAPI.class)) {
            citizens.when(CitizensAPI::getNPCRegistry).thenReturn(registry);
            var stage = new EscortStage(controller, plugin, "route");
            stage.started(quester);
            stage.tick();
            verify(plugin.following).follow(cloned, player, cloneProfile.options());
            stage.ended(quester);
            verify(plugin.following).release(cloned);
            verify(cloned).destroy();
        }
    }

    private EscortStage cloneStage() {
        var cloneProfile = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, null, true, false, -1, false, 10, 7, NpcDialog.cartelEnforcer());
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
        when(npcEntityLocation().clone()).thenReturn(new Location(mock(World.class), 0, 64, 0));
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
        var deathProfile = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, null, false, true, -1);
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
                EscortProfile.EndPolicy.STAY, null, false, false, -1, true, 10, 7);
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
                "Stay close, {player}! Heading to {x}, {y}, {z}.",
                List.of(new NpcDialog.Button("Info", "/lumifollow close")),
                new NpcDialog.Button("Close", "/lumifollow close", NpcDialog.Icon.CLOSE, "Close"),
                1,
                true
        );
        var dialogProfile = new EscortProfile(7, "world", 10, 64, 0, 4, FollowOptions.defaults(),
                EscortProfile.EndPolicy.STAY, null, false, false, -1, false, 6.0, 2.5, dialog);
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
            assertEquals("Stay close, Sab! Heading to 10.0, 64.0, 0.0.", captor.getValue().body());
        }
    }
}

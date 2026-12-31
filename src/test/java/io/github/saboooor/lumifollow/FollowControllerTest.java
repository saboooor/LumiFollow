package io.github.saboooor.lumifollow;

import net.citizensnpcs.api.ai.*;
import net.citizensnpcs.api.npc.*;
import net.citizensnpcs.api.astar.pathfinder.DoorExaminer;
import net.citizensnpcs.api.util.MemoryDataKey;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;
import java.util.UUID;
import static net.citizensnpcs.api.npc.NPC.Metadata.ACTIVATION_RANGE;
import static net.citizensnpcs.api.npc.NPC.Metadata.PATHFINDER_OPEN_DOORS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FollowControllerTest {
    private Plugin plugin;
    private NPC npc;
    private Player body, target;
    private World world;
    private Navigator navigator;
    private NavigatorParameters parameters;
    private BukkitScheduler scheduler;
    private BukkitTask task;
    private FollowController controller;

    @BeforeEach void setup() {
        plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        scheduler = mock(BukkitScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        task = mock(BukkitTask.class);
        when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), eq(1L), eq(1L))).thenReturn(task);
        npc = mock(NPC.class);
        when(npc.data()).thenReturn(mock(MetadataStore.class));
        navigator = mock(Navigator.class);
        when(npc.getNavigator()).thenReturn(navigator);
        parameters = mock(NavigatorParameters.class, RETURNS_SELF);
        when(navigator.getDefaultParameters()).thenReturn(parameters);
        when(navigator.getLocalParameters()).thenReturn(parameters);
        body = mock(Player.class);
        target = mock(Player.class);
        world = mock(World.class);
        when(npc.getEntity()).thenReturn(body);
        when(npc.isSpawned()).thenReturn(true);
        when(body.isValid()).thenReturn(true);
        when(target.isOnline()).thenReturn(true);
        when(target.getUniqueId()).thenReturn(UUID.randomUUID());
        when(body.getWorld()).thenReturn(world);
        when(target.getWorld()).thenReturn(world);
        when(body.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(target.getLocation()).thenReturn(new Location(world, 10, 64, 0));
        controller = new FollowController(plugin, npc, FollowOptions.defaults());
    }

    private MetadataStore useCitizensSettings() {
        var data = new SimpleMetadataStore();
        when(npc.data()).thenReturn(data);
        parameters = new NavigatorParameters().range(24).speedModifier(0.75F)
                .distanceMargin(0.5).useNewPathfinder(false).updatePathRate(17).stationaryTicks(40);
        when(navigator.getDefaultParameters()).thenReturn(parameters);
        when(navigator.getLocalParameters()).thenReturn(parameters);
        return data;
    }

    private void assertOriginalNavigation() {
        assertEquals(24, parameters.range());
        assertEquals(0.75F, parameters.speedModifier());
        assertEquals(0.5, parameters.distanceMargin());
        assertFalse(parameters.useNewPathfinder());
        assertEquals(17, parameters.updatePathRate());
        assertEquals(40, parameters.stationaryTicks());
        assertEquals(0, parameters.examiners().length);
    }

    @Test void escortUsesCitizensMetadataWithoutSavingOverridesOrAddingDefaultExaminers() {
        var data = useCitizensSettings();
        data.setPersistent(PATHFINDER_OPEN_DOORS, false);
        data.set(ACTIVATION_RANGE, 17);
        var path = new java.util.concurrent.atomic.AtomicReference<NavigatorParameters>();
        doAnswer(call -> { path.set(parameters.clone()); return null; }).when(navigator).setTarget(target, false);
        assertTrue(controller.follow(target));

        assertEquals(Boolean.TRUE, data.get(PATHFINDER_OPEN_DOORS));
        assertEquals(Integer.valueOf(64), data.get(ACTIVATION_RANGE));
        assertOriginalNavigation();
        assertEquals(64, path.get().range());
        assertEquals(1.15F, path.get().speedModifier());
        assertTrue(path.get().useNewPathfinder());
        assertEquals(10, path.get().updatePathRate());
        assertEquals(20, path.get().stationaryTicks());
        assertNotNull(path.get().stuckAction());
        var saved = new MemoryDataKey();
        data.saveTo(saved);
        assertFalse(saved.keyExists(PATHFINDER_OPEN_DOORS.getKey()));
        assertFalse(saved.keyExists(ACTIVATION_RANGE.getKey()));

        controller.stop();
        assertOriginalNavigation();
        assertEquals(Boolean.FALSE, data.get(PATHFINDER_OPEN_DOORS));
        assertEquals(Integer.valueOf(17), data.get(ACTIVATION_RANGE));
        data.saveTo(saved);
        assertEquals(Boolean.FALSE, saved.getRaw(PATHFINDER_OPEN_DOORS.getKey()));
        assertFalse(saved.keyExists(ACTIVATION_RANGE.getKey()));
    }

    @Test void leadDoesNotLeaveSettingsOnAnUnconfiguredNpcOrReplaceItsExaminers() {
        var data = useCitizensSettings();
        var customExaminer = new DoorExaminer();
        parameters.examiner(customExaminer);
        controller = new FollowController(plugin, npc, FollowOptions.defaults().withDoors(false));
        assertTrue(controller.lead(target, new Location(world, 30, 64, 0), 10, 7));
        assertEquals(Boolean.FALSE, data.get(PATHFINDER_OPEN_DOORS));
        controller.close();
        assertEquals(0, data.size());
        assertArrayEquals(new Object[]{customExaminer}, parameters.examiners());
        assertEquals(24, parameters.range());
    }

    @Test void leadBuildsEveryPathFromTheCurrentDefaultsAndRestoresInFlightEdits() {
        var data = useCitizensSettings();
        data.setPersistent(PATHFINDER_OPEN_DOORS, true);
        var destination = new Location(world, 30, 64, 0);
        var paths = new java.util.ArrayList<NavigatorParameters>();
        doAnswer(call -> {
            paths.add(parameters.clone());
            parameters.range(32);
            return null;
        }).when(navigator).setTarget(destination);
        assertTrue(controller.lead(target, destination, 12, 7));
        controller.tick();
        assertEquals(32, parameters.range());
        assertEquals(40, parameters.stationaryTicks());
        controller.tick();
        assertEquals(2, paths.size());
        for (var path : paths) {
            assertEquals(64, path.range());
            assertEquals(20, path.stationaryTicks());
            assertFalse(path.stuckAction().run(npc, navigator));
        }
        controller.stop();
        assertEquals(32, parameters.range());
        assertFalse(data.has(ACTIVATION_RANGE));
        var saved = new MemoryDataKey();
        data.saveTo(saved);
        assertEquals(Boolean.TRUE, saved.getRaw(PATHFINDER_OPEN_DOORS.getKey()));
    }

    @Test void stoppingPreservesLaterPluginEditsToIndividualSettings() {
        var data = useCitizensSettings();
        data.setPersistent(ACTIVATION_RANGE, 80);
        controller.follow(target);
        parameters.range(110).speedModifier(0.9F).updatePathRate(3);
        data.setPersistent(ACTIVATION_RANGE, 140);
        data.setPersistent(PATHFINDER_OPEN_DOORS, false);
        controller.stop();
        assertEquals(110, parameters.range());
        assertEquals(0.9F, parameters.speedModifier());
        assertEquals(3, parameters.updatePathRate());
        assertEquals(40, parameters.stationaryTicks());
        assertEquals(Integer.valueOf(140), data.get(ACTIVATION_RANGE));
        assertEquals(Boolean.FALSE, data.get(PATHFINDER_OPEN_DOORS));
    }

    @Test void sprintAndRetriesChangeOnlyTheCurrentPath() {
        useCitizensSettings();
        controller = new FollowController(plugin, npc,
                FollowOptions.defaults().withClimbing(false, 6, 100).withDoors(false));
        var paths = new java.util.ArrayList<NavigatorParameters>();
        doAnswer(call -> { paths.add(parameters.clone()); return null; }).when(navigator).setTarget(target, false);
        assertTrue(controller.follow(target));
        when(navigator.isNavigating()).thenReturn(true);
        when(navigator.getLocalParameters()).thenReturn(paths.getFirst());
        when(target.isSprinting()).thenReturn(true);
        when(target.getLocation()).thenReturn(new Location(world, 12, 64, 0));
        controller.tick();
        assertEquals(1.5F, paths.getFirst().speedModifier());
        assertOriginalNavigation();

        parameters.range(105);
        when(navigator.isNavigating()).thenReturn(false);
        for (int i = 0; i < 10; i++) controller.tick();
        assertEquals(2, paths.size());
        assertEquals(64, paths.getLast().range());
        assertEquals(1.15F, paths.getLast().speedModifier());
        assertEquals(105, parameters.range());
        controller.stop();
        assertEquals(105, parameters.range());
    }

    @Test void synchronousReleaseRestoresSettingsBeforeTheNpcCanBeReused() {
        var data = useCitizensSettings();
        var original = mock(StuckAction.class);
        parameters.stuckAction(original);
        doAnswer(call -> {
            assertEquals(64, parameters.range());
            controller.close();
            assertOriginalNavigation();
            assertSame(original, parameters.stuckAction());
            assertEquals(0, data.size());
            parameters.range(64);
            return null;
        }).when(navigator).setTarget(target, false);
        assertFalse(controller.follow(target));
        assertEquals(64, parameters.range());
    }

    @Test void failedSchedulingCannotLeaveAnyNavigationSettingsBehind() {
        var data = useCitizensSettings();
        when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), eq(1L), eq(1L)))
                .thenThrow(new IllegalStateException("disabled"));
        assertThrows(IllegalStateException.class, () -> controller.follow(target));
        assertFalse(controller.isFollowing());
        assertOriginalNavigation();
        assertEquals(0, data.size());
    }

    @Test void navigationFailureRestoresSettingsAndOriginalPersistence() {
        var data = useCitizensSettings();
        data.setPersistent(ACTIVATION_RANGE, 81);
        doThrow(new IllegalStateException("despawned")).when(navigator).setTarget(target, false);
        assertThrows(IllegalStateException.class, () -> controller.follow(target));
        assertOriginalNavigation();
        assertFalse(data.has(PATHFINDER_OPEN_DOORS));
        var saved = new MemoryDataKey();
        data.saveTo(saved);
        assertEquals(81, saved.getRaw(ACTIVATION_RANGE.getKey()));
        verify(task).cancel();
    }

    @Test void leadingWaitsAndResumesOnlyAfterPlayerCatchesUp() {
        Location destination = new Location(world, 30, 64, 0);
        assertTrue(controller.lead(target, destination, 10, 7));
        clearInvocations(navigator);
        when(target.getLocation()).thenReturn(new Location(world, 11, 64, 0));
        controller.tick();
        assertTrue(controller.isWaiting());
        verify(navigator, never()).setTarget(any(Location.class));
        when(target.getLocation()).thenReturn(new Location(world, 8, 64, 0));
        controller.tick();
        assertTrue(controller.isWaiting());
        when(target.getLocation()).thenReturn(new Location(world, 7, 64, 0));
        controller.tick();
        assertFalse(controller.isWaiting());
        verify(navigator).setTarget(destination);
        assertFalse(controller.teleportCloser(target));
        assertTrue(controller.lead(target, destination, 10, 7));
        verify(scheduler, times(1)).runTaskTimer(eq(plugin), any(Runnable.class), eq(1L), eq(1L));
    }
    @Test void leadingWaitsAcrossWorldsAndStopsAtDestination() {
        Location destination = new Location(world, 30, 64, 0);
        controller.lead(target, destination, 10, 7);
        // Location holds a weak world reference. Keep it loaded through the player.
        World otherWorld = mock(World.class);
        when(target.getWorld()).thenReturn(otherWorld);
        when(target.getLocation()).thenReturn(new Location(otherWorld, 0, 64, 0));
        controller.tick();
        assertTrue(controller.isWaiting());
        when(body.getLocation()).thenReturn(destination);
        when(target.getWorld()).thenReturn(world);
        when(target.getLocation()).thenReturn(destination);
        clearInvocations(navigator);
        controller.tick();
        verify(navigator, never()).setTarget(any(Location.class));
        assertTrue(controller.isLeading());
        controller.stop();
        assertFalse(controller.isLeading());
    }
    @Test void navigationCallbackCanReleaseTheControllerDuringStartup() {
        try (LumiFollow service = new LumiFollow(plugin)) {
            var session = service.controller(npc, FollowOptions.defaults());
            doAnswer(call -> { service.release(npc); return null; }).when(navigator).setTarget(target, false);
            assertFalse(session.follow(target));
            assertFalse(session.isFollowing());
            assertTrue(service.controllers().isEmpty());
            verify(task).cancel();
        }
    }

    @Test void shutdownAllowsNestedReleaseOfAnotherController() {
        LumiFollow service = new LumiFollow(plugin);
        NPC second = mock(NPC.class);
        Navigator otherNavigator = mock(Navigator.class);
        when(second.getNavigator()).thenReturn(otherNavigator);
        var firstSession = service.controller(npc, FollowOptions.defaults());
        var secondSession = service.controller(second, FollowOptions.defaults());
        doAnswer(call -> { service.release(second); return null; }).when(navigator).cancelNavigation();
        doAnswer(call -> { service.release(npc); return null; }).when(otherNavigator).cancelNavigation();
        assertDoesNotThrow(service::close);
        assertTrue(service.controllers().isEmpty());
        assertFalse(firstSession.follow(target));
        assertFalse(secondSession.follow(target));
        verify(navigator).cancelNavigation();
        verify(otherNavigator).cancelNavigation();
    }

    @Test void stopRestoresThePriorCitizensCallbackUnlessAnotherPluginReplacedIt() {
        StuckAction original = mock(StuckAction.class);
        when(parameters.stuckAction()).thenReturn(original);
        controller.follow(target);
        var installed = org.mockito.ArgumentCaptor.forClass(StuckAction.class);
        verify(parameters).stuckAction(installed.capture());
        when(parameters.stuckAction()).thenReturn(installed.getValue());
        controller.stop();
        verify(parameters).stuckAction(original);

        when(parameters.stuckAction()).thenReturn(original);
        controller.follow(target);
        when(parameters.stuckAction()).thenReturn(mock(StuckAction.class));
        controller.close();
        verify(parameters, times(1)).stuckAction(original);
    }

    @Test void cancellationCallbackCannotRestartAClosingController() {
        controller.follow(target);
        doAnswer(call -> {
            assertFalse(controller.follow(target));
            controller.stop();
            return null;
        }).when(navigator).cancelNavigation();
        controller.close();
        verify(task).cancel();
        assertFalse(controller.isFollowing());
    }

    @Test void navigationStartupFailureLeavesNoRunningTask() {
        doThrow(new IllegalStateException("despawned")).when(navigator).setTarget(target, false);
        assertThrows(IllegalStateException.class, () -> controller.follow(target));
        assertFalse(controller.isFollowing());
        verify(task).cancel();
    }

    @Test void startingALeadDoesNotBrieflyTargetThePlayer() {
        assertTrue(controller.lead(target, new Location(world, 30, 64, 0), 10, 7));
        verify(navigator, never()).setTarget(target, false);
    }

    @Test void deferredTeleportDoesNotAffectAReplacementSession() {
        try (var service = new LumiFollow(plugin); var safe = mockStatic(SafeLocations.class)) {
            service.follow(npc, target, FollowOptions.defaults());
            var event = mock(org.bukkit.event.player.PlayerChangedWorldEvent.class);
            when(event.getPlayer()).thenReturn(target);
            service.onWorldChange(event);
            var pending = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), pending.capture());
            service.release(npc);
            service.follow(npc, target, FollowOptions.defaults());
            pending.getValue().run();
            safe.verifyNoInteractions();
        }
    }

    private Player reconnect() {
        Player next = mock(Player.class);
        UUID id = target.getUniqueId();
        when(next.getUniqueId()).thenReturn(id);
        when(next.isOnline()).thenReturn(true);
        when(next.getWorld()).thenReturn(world);
        when(next.getLocation()).thenReturn(new Location(world, 14, 64, 0));
        when(target.isOnline()).thenReturn(false);
        return next;
    }

    @Test void reconnectRebindsFollowingAndAnOldQuitCannotStopTheNewPlayer() {
        try (var service = new LumiFollow(plugin)) {
            var session = service.follow(npc, target, FollowOptions.defaults());
            Player next = reconnect();
            service.follow(npc, next, FollowOptions.defaults());
            assertSame(next, session.target());
            verify(navigator).setTarget(next, false);
            var quit = mock(org.bukkit.event.player.PlayerQuitEvent.class);
            when(quit.getPlayer()).thenReturn(target);
            service.onQuit(quit);
            assertSame(next, session.target());
            when(quit.getPlayer()).thenReturn(next);
            service.onQuit(quit);
            assertFalse(session.isFollowing());
        }
    }

    @Test void reconnectRebindsAnUnchangedLeadRoute() {
        Location route = new Location(world, 70, 64, 0);
        assertTrue(controller.lead(target, route, 20, 15));
        Player next = reconnect();
        assertTrue(controller.lead(next, route, 20, 15));
        controller.tick();
        assertSame(next, controller.target());
        verify(navigator).setTarget(route);
    }

    private NPC secondNpc() {
        NPC second = mock(NPC.class);
        Player otherBody = mock(Player.class);
        Navigator otherNavigator = mock(Navigator.class);
        when(second.isSpawned()).thenReturn(true);
        when(second.getEntity()).thenReturn(otherBody);
        when(second.data()).thenReturn(mock(MetadataStore.class));
        when(second.getNavigator()).thenReturn(otherNavigator);
        when(otherNavigator.getDefaultParameters()).thenReturn(mock(NavigatorParameters.class, RETURNS_SELF));
        when(otherBody.isValid()).thenReturn(true);
        when(otherBody.getWorld()).thenReturn(world);
        when(otherBody.getLocation()).thenReturn(new Location(world, -5, 64, 0));
        return second;
    }

    @Test void coalescingKeepsBothNpcsFollowingAtTheMostRecentTeleport() {
        try (var service = new LumiFollow(plugin); var safe = mockStatic(SafeLocations.class)) {
            var change = mock(org.bukkit.event.player.PlayerChangedWorldEvent.class);
            when(change.getPlayer()).thenReturn(target);
            service.follow(npc, target, FollowOptions.defaults());
            service.onWorldChange(change);
            NPC second = secondNpc();
            service.follow(second, target, FollowOptions.defaults());
            service.onWorldChange(change);
            var landing = new Location(world, 7, 64, 0);
            safe.when(() -> SafeLocations.findNear(target.getLocation(), 4, 8)).thenReturn(landing);
            var pending = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), pending.capture());
            pending.getValue().run();
            verify(npc).teleport(eq(landing), any());
            verify(second).teleport(eq(landing), any());
        }
    }

    @Test void oneFailedRecoveryDoesNotSkipOtherFollowersOfThatPlayer() {
        when(plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        try (var service = new LumiFollow(plugin); var safe = mockStatic(SafeLocations.class)) {
            var change = mock(org.bukkit.event.player.PlayerChangedWorldEvent.class);
            when(change.getPlayer()).thenReturn(target);
            service.follow(npc, target, FollowOptions.defaults());
            NPC second = secondNpc();
            service.follow(second, target, FollowOptions.defaults());
            var landing = new Location(world, 7, 64, 0);
            var failure = new IllegalStateException("world temporarily unavailable");
            safe.when(() -> SafeLocations.findNear(target.getLocation(), 4, 8)).thenThrow(failure).thenReturn(landing);
            service.onWorldChange(change);
            var pending = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), pending.capture());
            pending.getValue().run();
            verify(plugin.getLogger()).log(any(), anyString(), same(failure));
            safe.verify(() -> SafeLocations.findNear(target.getLocation(), 4, 8), times(2));
            service.onWorldChange(change);
            verify(scheduler, times(2)).runTask(eq(plugin), pending.capture());
            pending.getValue().run();
            verify(npc, atLeastOnce()).teleport(eq(landing), any());
            verify(second, atLeastOnce()).teleport(eq(landing), any());
        }
    }

    @Test void oneBrokenNavigatorCannotPreventServiceShutdown() {
        when(plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        var service = new LumiFollow(plugin);
        var first = service.follow(npc, target, FollowOptions.defaults());
        var second = service.follow(secondNpc(), target, FollowOptions.defaults());
        var failure = new IllegalStateException("navigator already disabled");
        doThrow(failure).when(navigator).cancelNavigation();
        service.close();
        assertTrue(service.controllers().isEmpty());
        assertFalse(first.isFollowing());
        assertFalse(second.isFollowing());
        verify(plugin.getLogger()).log(any(), anyString(), same(failure));
        service.close();
    }

    @Test void anotherTeleportAfterRetargetingUsesOnlyTheNewSession() {
        try (var service = new LumiFollow(plugin); var safe = mockStatic(SafeLocations.class)) {
            var change = mock(org.bukkit.event.player.PlayerChangedWorldEvent.class);
            when(change.getPlayer()).thenReturn(target);
            var session = service.follow(npc, target, FollowOptions.defaults());
            service.onWorldChange(change);
            session.stop();
            session.follow(target);
            service.onWorldChange(change);
            var landing = new Location(world, 7, 64, 0);
            safe.when(() -> SafeLocations.findNear(target.getLocation(), 4, 8)).thenReturn(landing);
            var pending = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), pending.capture());
            pending.getValue().run();
            verify(npc).teleport(eq(landing), any());
        }
    }

    @Test void repeatedFollowingDoesNotCreateDuplicateTasksAndStopCanResume() {
        assertTrue(controller.follow(target));
        assertTrue(controller.follow(target));
        verify(scheduler, times(1)).runTaskTimer(eq(plugin), any(Runnable.class), eq(1L), eq(1L));
        controller.stop();
        verify(task).cancel();
        assertFalse(controller.isFollowing());
        assertTrue(controller.follow(target));
        verify(scheduler, times(2)).runTaskTimer(eq(plugin), any(Runnable.class), eq(1L), eq(1L));
    }
    @Test void reachingPlayerPausesMovementButKeepsFollowingWhenTheyLeave() {
        controller = new FollowController(plugin, npc, FollowOptions.defaults().withClimbing(false, 6, 100));
        controller.follow(target);
        when(target.getLocation()).thenReturn(new Location(world, 1, 64, 0));
        controller.tick();
        assertTrue(controller.isFollowing());
        verify(task, never()).cancel();
        clearInvocations(navigator);
        when(target.getLocation()).thenReturn(new Location(world, 10, 64, 0));
        when(navigator.isNavigating()).thenReturn(false);
        // No ground assist needed for this test; avoid reading terrain through mocks.
        when(body.isOnGround()).thenReturn(false);
        for (int i = 0; i < 10; i++) controller.tick();
        verify(navigator).setTarget(target, false);
    }
    @Test void retargetingCancelsPreviousTaskAndSwitchesPlayer() {
        controller.follow(target);
        Player other = mock(Player.class);
        when(other.getUniqueId()).thenReturn(UUID.randomUUID());
        when(other.isOnline()).thenReturn(true);
        when(other.getLocation()).thenReturn(new Location(world, 20, 64, 0));
        assertTrue(controller.follow(other));
        assertSame(other, controller.target());
        verify(task).cancel();
        verify(navigator).setTarget(other, false);
    }
    @Test void closeIsIdempotentAndCannotBeRestarted() {
        controller.follow(target);
        controller.close(); controller.close();
        verify(task).cancel();
        assertFalse(controller.follow(target));
        assertFalse(controller.isFollowing());
    }
    @Test void unavailableTargetStopsTask() {
        controller.follow(target);
        when(target.isOnline()).thenReturn(false);
        controller.tick();
        verify(task).cancel();
        assertFalse(controller.isFollowing());
    }
    @Test void disablingRecoveryNeverTeleportsOrSearchesForLandings() {
        controller = new FollowController(plugin, npc, FollowOptions.defaults().withClimbing(false, 6, 100).withRecovery(false, false, false));
        controller.follow(target);
        when(target.getLocation()).thenReturn(new Location(world, 500, 64, 0));
        when(body.isOnGround()).thenReturn(false);
        try (MockedStatic<SafeLocations> safe = mockStatic(SafeLocations.class)) {
            for (int i = 0; i < 60; i++) controller.tick();
            assertFalse(controller.teleportCloser(target));
            safe.verifyNoInteractions();
        }
        verify(npc, never()).teleport(any(), any());
    }
    @Test void unsafeRecoveryDoesNotFallBackToUncheckedPlayerLocation() {
        try (MockedStatic<SafeLocations> safe = mockStatic(SafeLocations.class)) {
            assertFalse(controller.teleportCloser(target));
            verify(npc, never()).teleport(any(), any());
        }
    }
    @Test void disallowedWorldChangeStopsFollowing() {
        controller = new FollowController(plugin, npc, FollowOptions.defaults().withRecovery(true, true, false));
        controller.follow(target);
        World other = mock(World.class);
        when(target.getLocation()).thenReturn(new Location(other, 10, 64, 0));
        controller.tick();
        assertFalse(controller.isFollowing());
        verify(npc, never()).teleport(any(), any());
    }

    private Location moveTarget(World destinationWorld, double x) {
        Location goal = new Location(destinationWorld, x, 64, 0);
        when(target.getWorld()).thenReturn(destinationWorld);
        when(target.getLocation()).thenReturn(goal);
        return goal;
    }

    @Test void retryingAQuestInAnotherWorldNeverStartsAForbiddenPath() {
        controller = new FollowController(plugin, npc, FollowOptions.defaults().withRecovery(true, true, false));
        moveTarget(mock(World.class), 10);
        assertFalse(controller.follow(target));
        assertFalse(controller.follow(target));
        verifyNoInteractions(scheduler);
        verifyNoInteractions(navigator);
        moveTarget(world, 10);
        assertTrue(controller.follow(target));
        verify(navigator).setTarget(target, false);
    }

    @Test void allowedCrossWorldStartTargetsThePlayerOnlyAfterRecovery() {
        World other = mock(World.class);
        Location goal = moveTarget(other, 10), landing = new Location(other, 6, 64, 0);
        assertTrue(controller.follow(target));
        verify(navigator, never()).setTarget(target, false);
        doAnswer(call -> {
            when(body.getWorld()).thenReturn(other);
            when(body.getLocation()).thenReturn(landing);
            return null;
        }).when(npc).teleport(eq(landing), any());
        try (var safe = mockStatic(SafeLocations.class)) {
            safe.when(() -> SafeLocations.findNear(goal, 4, 8)).thenReturn(landing);
            controller.tick();
            controller.tick();
            verify(navigator).setTarget(target, false);
        }
    }

    @Test void worldMismatchPausesTheOldPathAndReturningRestartsItImmediately() {
        var options = FollowOptions.defaults().withRecovery(false, false, true).withDoors(false).withClimbing(false, 6, 100);
        controller = new FollowController(plugin, npc, options);
        assertTrue(controller.follow(target));
        clearInvocations(navigator);
        when(navigator.isNavigating()).thenReturn(true);
        moveTarget(mock(World.class), 10);
        controller.tick();
        controller.tick();
        verify(navigator).cancelNavigation();
        verify(navigator, never()).setTarget(target, false);
        verify(npc, never()).teleport(any(), any());
        assertTrue(controller.isFollowing());
        moveTarget(world, 10);
        when(navigator.isNavigating()).thenReturn(false);
        controller.tick();
        verify(navigator).setTarget(target, false);
    }

    @Test void regularDistanceRecoverySupersedesQueuedTeleportForTheSameMove() {
        controller.follow(target);
        Location goal = moveTarget(world, 500), landing = new Location(world, 496, 64, 0);
        Runnable queued = controller.deferredRecovery(target);
        doAnswer(call -> {
            when(body.getLocation()).thenReturn(landing);
            return null;
        }).when(npc).teleport(eq(landing), any());
        try (var safe = mockStatic(SafeLocations.class)) {
            safe.when(() -> SafeLocations.findNear(goal, 4, 8)).thenReturn(landing);
            controller.tick();
            queued.run();
            verify(npc).teleport(eq(landing), any());
            verify(body).setFallDistance(0);
        }
    }

    @Test void cancelledDeferredRecoveryCannotRetryImmediatelyButANewTeleportCan() {
        controller.follow(target);
        Location goal = moveTarget(world, 500), landing = new Location(world, 496, 64, 0);
        try (var safe = mockStatic(SafeLocations.class)) {
            safe.when(() -> SafeLocations.findNear(goal, 4, 8)).thenReturn(landing);
            controller.deferredRecovery(target).run();
            controller.tick();
            verify(npc).teleport(eq(landing), any());
            Location next = moveTarget(world, 900), nextLanding = new Location(world, 897, 64, 0);
            safe.when(() -> SafeLocations.findNear(next, 4, 8)).thenReturn(nextLanding);
            controller.deferredRecovery(target).run();
            verify(npc).teleport(eq(nextLanding), any());
        }
    }
    @Test void sprintingRequiresTargetToActuallyMoveAway() {
        Location pursuer = new Location(world, 0, 64, 0), previous = new Location(world, 5, 64, 0);
        assertTrue(FollowController.runningAway(pursuer, previous, new Location(world, 5.3, 64, 0), true));
        assertFalse(FollowController.runningAway(pursuer, previous, new Location(world, 4.7, 64, 0), true));
        assertFalse(FollowController.runningAway(pursuer, previous, previous, true));
        assertFalse(FollowController.runningAway(pursuer, previous, new Location(world, 5.3, 64, 0), false));
    }
    @Test void serviceReturnsOneControllerAndReleaseDisposesIt() {
        LumiFollow service = new LumiFollow(plugin);
        FollowController first = service.controller(npc, FollowOptions.defaults());
        assertSame(first, service.controller(npc, FollowOptions.defaults()));
        first.follow(target);
        service.release(npc);
        verify(task).cancel();
        assertFalse(first.follow(target));
        assertNotSame(first, service.controller(npc, FollowOptions.defaults()));
        service.close();
        assertThrows(IllegalStateException.class, () -> service.controller(npc, FollowOptions.defaults()));
    }
    @Test void teleportEventsAreDeferredAndCoalescedAndStoppedSessionsStayStopped() {
        LumiFollow service = new LumiFollow(plugin);
        FollowController session = service.follow(npc, target, FollowOptions.defaults());
        org.bukkit.event.player.PlayerTeleportEvent teleport = mock(org.bukkit.event.player.PlayerTeleportEvent.class);
        when(teleport.getPlayer()).thenReturn(target);
        Location destination = target.getLocation();
        when(teleport.getTo()).thenReturn(destination);
        org.bukkit.event.player.PlayerChangedWorldEvent worldChange = mock(org.bukkit.event.player.PlayerChangedWorldEvent.class);
        when(worldChange.getPlayer()).thenReturn(target);
        service.onTeleport(teleport);
        service.onWorldChange(worldChange);
        org.mockito.ArgumentCaptor<Runnable> pending = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(1)).runTask(eq(plugin), pending.capture());
        session.stop();
        try (MockedStatic<SafeLocations> safe = mockStatic(SafeLocations.class)) {
            pending.getValue().run();
            safe.verifyNoInteractions();
        }
        service.close();
    }
    @Test void aCancelledPathCannotRecoverForAReplacementSession() {
        useCitizensSettings();
        var paths = new java.util.ArrayList<NavigatorParameters>();
        doAnswer(call -> { paths.add(parameters.clone()); return null; }).when(navigator).setTarget(target, false);
        assertTrue(controller.follow(target));
        Runnable deferred = controller.deferredRecovery(target);
        controller.stop();
        assertTrue(controller.follow(target));
        try (var safe = mockStatic(SafeLocations.class)) {
            assertFalse(paths.getFirst().stuckAction().run(npc, navigator));
            deferred.run();
            safe.verifyNoInteractions();
            assertFalse(paths.getLast().stuckAction().run(npc, navigator));
            safe.verify(() -> SafeLocations.findNear(target.getLocation(), 4, 8));
        }
    }

    @Test void cancellationReleasingTheNpcPreventsTheOldRecoveryFromMovingIt() {
        var data = useCitizensSettings();
        assertTrue(controller.follow(target));
        doAnswer(call -> { controller.close(); return null; }).when(navigator).cancelNavigation();
        assertFalse(controller.teleport(new Location(world, 6, 64, 0)));
        verify(npc, never()).teleport(any(), any());
        assertEquals(0, data.size());
        assertOriginalNavigation();
    }

    @Test void explicitPersistentEditsSurviveEvenWhenTheyMatchTheTemporaryValue() {
        var data = useCitizensSettings();
        assertTrue(controller.follow(target));
        data.setPersistent(ACTIVATION_RANGE, 64);
        controller.stop();
        var saved = new MemoryDataKey();
        data.saveTo(saved);
        assertEquals(64, saved.getRaw(ACTIVATION_RANGE.getKey()));
        assertFalse(data.has(PATHFINDER_OPEN_DOORS));
    }

    @Test void successfulRecoveryResetsMotionAndResumesNavigation() {
        controller.follow(target);
        Location landing = new Location(world, 6, 64, 0);
        doAnswer(call -> { when(body.getLocation()).thenReturn(landing); return null; })
                .when(npc).teleport(eq(landing), any());
        try (MockedStatic<SafeLocations> safe = mockStatic(SafeLocations.class)) {
            safe.when(() -> SafeLocations.findNear(target.getLocation(), 4, 8)).thenReturn(landing);
            assertTrue(controller.teleportCloser(target));
        }
        verify(body).setVelocity(new org.bukkit.util.Vector());
        verify(navigator, times(2)).setTarget(target, false);
    }
    @Test void delayedCrossWorldRecoveryResumesOnceWithoutComparingDifferentWorlds() {
        var options = FollowOptions.defaults().withDoors(false).withClimbing(false, 6, 100);
        controller = new FollowController(plugin, npc, options);
        controller.follow(target);
        controller.tick(); // Record the NPC's location in the original world.
        World other = mock(World.class);
        Location goal = new Location(other, 10, 64, 0), landing = new Location(other, 5, 64, 0);
        when(target.getWorld()).thenReturn(other);
        when(target.getLocation()).thenReturn(goal);
        try (var safe = mockStatic(SafeLocations.class)) {
            safe.when(() -> SafeLocations.findNear(goal, 4, 8)).thenReturn(landing);
            controller.tick();
            assertFalse(controller.teleportCloser(target));
            for (int i = 0; i < 4; i++) controller.tick();
            verify(npc).teleport(eq(landing), any());
            verify(body, never()).setFallDistance(0);
            when(body.getWorld()).thenReturn(other);
            when(body.getLocation()).thenReturn(landing);
            controller.tick();
            controller.tick();
            verify(body).setFallDistance(0);
            verify(navigator, times(2)).setTarget(target, false);
            assertTrue(controller.isFollowing());
        }
    }

    @Test void cancelledCrossWorldRecoveryTimesOutAndCanRetry() {
        controller.follow(target);
        World other = mock(World.class);
        Location goal = new Location(other, 10, 64, 0), landing = new Location(other, 5, 64, 0);
        when(target.getWorld()).thenReturn(other);
        when(target.getLocation()).thenReturn(goal);
        try (var safe = mockStatic(SafeLocations.class)) {
            safe.when(() -> SafeLocations.findNear(goal, 4, 8)).thenReturn(landing);
            for (int i = 0; i < 21; i++) controller.tick();
            verify(npc, times(2)).teleport(eq(landing), any());
            verify(body, never()).setFallDistance(0);
            verify(navigator).setTarget(target, false);
        }
    }

    @Test void externalWorldChangeClearsPreviousMovementSample() {
        controller.follow(target);
        controller.tick();
        World other = mock(World.class);
        when(body.getWorld()).thenReturn(other);
        when(body.getLocation()).thenReturn(new Location(other, 1, 63, 0));
        when(target.getWorld()).thenReturn(other);
        when(target.getLocation()).thenReturn(new Location(other, 10, 63, 0));
        assertDoesNotThrow(controller::tick);
    }

    @Test void cancelledNpcTeleportReportsFailure() {
        Location landing = new Location(world, 6, 64, 0);
        // A cancelled NPC teleport leaves its location unchanged.
        assertFalse(controller.teleport(landing));
        verify(body, never()).setVelocity(any());
    }
    @Test void targetDeathAndOwnerDisableCleanUpSessionsWithoutDestroyingNpc() {
        LumiFollow service = new LumiFollow(plugin);
        FollowController session = service.follow(npc, target, FollowOptions.defaults());
        org.bukkit.event.entity.PlayerDeathEvent death = mock(org.bukkit.event.entity.PlayerDeathEvent.class);
        when(death.getEntity()).thenReturn(target);
        service.onDeath(death);
        assertFalse(session.isFollowing());
        session.follow(target);
        org.bukkit.event.server.PluginDisableEvent disable = mock(org.bukkit.event.server.PluginDisableEvent.class);
        when(disable.getPlugin()).thenReturn(plugin);
        service.onDisable(disable);
        assertFalse(session.isFollowing());
        assertFalse(session.follow(target));
        verify(npc, never()).destroy();
        assertThrows(IllegalStateException.class, () -> service.controller(npc, FollowOptions.defaults()));
    }
    @Test void automaticRecoveryNeverTeleportsSharedVehiclesOrPassengers() {
        controller.follow(target);
        var boat = mock(org.bukkit.entity.Entity.class);
        when(body.getVehicle()).thenReturn(boat);
        when(target.getVehicle()).thenReturn(boat);
        try (var safe = mockStatic(SafeLocations.class)) {
            assertFalse(controller.teleportCloser(target));
            when(body.getVehicle()).thenReturn(null);
            when(body.getPassengers()).thenReturn(java.util.List.of(target));
            assertFalse(controller.teleportCloser(target));
            safe.verifyNoInteractions();
        }
        verify(body, never()).leaveVehicle();
        verify(npc, never()).teleport(any(), any());
    }

    @Test void recoveryRequiresSuccessfulDismountFromAnOldVehicle() {
        controller.follow(target);
        var boat = mock(org.bukkit.entity.Entity.class);
        when(body.getVehicle()).thenReturn(boat);
        when(body.leaveVehicle()).thenReturn(false, true);
        Location landing = new Location(world, 6, 64, 0);
        try (var safe = mockStatic(SafeLocations.class)) {
            safe.when(() -> SafeLocations.findNear(target.getLocation(), 4, 8)).thenReturn(landing);
            assertFalse(controller.teleportCloser(target));
            verify(npc, never()).teleport(any(), any());
            controller.teleportCloser(target);
            var order = inOrder(body, npc);
            order.verify(body, times(2)).leaveVehicle();
            order.verify(npc).teleport(eq(landing), any());
        }
    }

    @Test void switchingBoatsLeavesTheOldOneBeforeBoardingTheNewOne() {
        controller = new FollowController(plugin, npc, FollowOptions.defaults().withVehicles(true));
        controller.follow(target);
        var oldBoat = mock(org.bukkit.entity.Entity.class);
        var newBoat = mock(org.bukkit.entity.Entity.class);
        when(body.isInsideVehicle()).thenReturn(true);
        when(body.getVehicle()).thenReturn(oldBoat);
        when(body.leaveVehicle()).thenReturn(true);
        when(newBoat.isValid()).thenReturn(true);
        when(newBoat.addPassenger(body)).thenReturn(true);
        when(target.getVehicle()).thenReturn(newBoat);
        when(target.getLocation()).thenReturn(new Location(world, 3, 64, 0));
        controller.tick();
        var order = inOrder(body, newBoat);
        order.verify(body).leaveVehicle();
        order.verify(newBoat).addPassenger(body);
    }

    @Test void mountsTargetVehicleWhenEnabledAndDismountsWhenTargetExits() {
        controller = new FollowController(plugin, npc, FollowOptions.defaults().withVehicles(true));
        controller.follow(target);
        org.bukkit.entity.Entity boat = mock(org.bukkit.entity.Entity.class);
        when(boat.isValid()).thenReturn(true);
        when(boat.getPassengers()).thenReturn(java.util.List.of(target));
        when(boat.addPassenger(body)).thenReturn(true);
        when(target.getVehicle()).thenReturn(boat);
        when(target.getLocation()).thenReturn(new Location(world, 3, 64, 0));

        controller.tick();
        verify(boat).addPassenger(body);

        when(body.getVehicle()).thenReturn(boat);
        when(body.isInsideVehicle()).thenReturn(true);
        controller.tick();
        assertTrue(controller.isFollowing());

        when(target.getVehicle()).thenReturn(null);
        controller.tick();
        verify(body).leaveVehicle();
    }
}

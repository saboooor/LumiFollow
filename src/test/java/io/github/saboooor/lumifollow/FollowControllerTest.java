package io.github.saboooor.lumifollow;

import net.citizensnpcs.api.ai.*;
import net.citizensnpcs.api.npc.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;
import java.util.UUID;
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

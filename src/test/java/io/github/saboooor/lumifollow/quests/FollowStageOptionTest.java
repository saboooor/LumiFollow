package io.github.saboooor.lumifollow.quests;

import fr.skytasul.quests.api.QuestsAPI;
import fr.skytasul.quests.api.players.PlayerQuester;
import fr.skytasul.quests.api.stages.*;
import io.github.saboooor.lumifollow.*;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FollowStageOptionTest {
    MockedStatic<QuestsAPI> apiMock;
    LumiFollowPlugin plugin;
    StageTypeRegistry types;
    StageController controller;
    PlayerQuester quester;
    Player player;
    NPC npc;
    FollowStageOption<TestStage> option;
    UUID entityId = UUID.randomUUID();

    static class TestStage extends AbstractStage {
        TestStage(StageController controller) { super(controller); }
        @Override public String getDefaultDescription(StageDescriptionPlaceholdersContext context) { return "Test"; }
    }
    @BeforeEach void setup() throws Exception {
        QuestsAPI api = mock(QuestsAPI.class);
        apiMock = mockStatic(QuestsAPI.class);
        apiMock.when(QuestsAPI::getAPI).thenReturn(api);
        types = new StageTypeRegistry();
        when(api.getStages()).thenReturn(types);
        plugin = mock(LumiFollowPlugin.class);
        for (String name : List.of("followOptions", "activeFollowOptions", "stages")) {
            var field = LumiFollowPlugin.class.getDeclaredField(name);
            field.setAccessible(true); field.set(plugin, new HashSet<>());
        }
        var field = LumiFollowPlugin.class.getDeclaredField("leases");
        field.setAccessible(true); field.set(plugin, new NpcLeases());
        plugin.following = mock(LumiFollow.class);
        when(plugin.configuredDialog(anyString())).thenCallRealMethod();
        when(plugin.isEnabled()).thenReturn(true);
        doCallRealMethod().when(plugin).registerFollowOption();
        plugin.registerFollowOption(); // Register before the consuming plugin's custom stage exists.
        var type = new StageType<TestStage>("test", TestStage.class, "Test",
                (section, ctrl) -> new TestStage(ctrl), mock(ItemStack.class), context -> null);
        types.register(type);
        controller = mock(StageController.class);
        doReturn(type).when(controller).getStageType();
        var stage = new TestStage(controller);
        when(controller.getStage()).thenReturn(stage);
        option = (FollowStageOption<TestStage>) stage.getOptions().stream()
                .filter(value -> value instanceof FollowStageOption).findFirst().orElseThrow();
        quester = mock(PlayerQuester.class);
        player = mock(Player.class);
        when(quester.getPlayer()).thenReturn(Optional.of(player));
        when(player.isOnline()).thenReturn(true);
        when(controller.hasStarted(quester)).thenReturn(true);
        when(controller.getData(quester, "npc", String.class)).thenReturn(entityId.toString());
        npc = mock(NPC.class);
        when(npc.isSpawned()).thenReturn(true);
        when(npc.getEntity()).thenReturn(player);
        option.stageLoad(controller);
    }
    @AfterEach void cleanup() { option.stopAll(); apiMock.close(); }

    private void enable() {
        var yaml = new YamlConfiguration();
        yaml.set("enabled", true);
        yaml.set("open-doors", false);
        option.load(yaml);
    }
    @Test void solicitationPublishesReadyOnceAndKeepsObjectiveOwnedByProvider() {
        var yaml = new YamlConfiguration();
        yaml.set("enabled", true);
        yaml.set("soliciting", true);
        option.load(yaml);
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(player.isValid()).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new org.bukkit.Location(world, 0, 64, 0));
        when(player.hasLineOfSight(player)).thenReturn(true);
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            option.stageStart(quester, controller);
            option.tick();
            option.tick();
            verify(controller, times(1)).updateObjective(quester, "solicitation", "READY");
            verify(controller, never()).finishStage(any());
            option.stageEnd(quester, controller);
            verify(plugin.following).release(npc);
        }
        var saved = new YamlConfiguration();
        option.clone().save(saved);
        assertTrue(saved.getBoolean("soliciting"));
        assertEquals(60, saved.getInt("approach-timeout-seconds"));
        assertEquals("solicitation", saved.getString("status-data"));
    }

    @Test void onlyOptionsWithActiveQuestersReceiveDialogDispatch() {
        var yaml = new YamlConfiguration();
        yaml.set("dialog", "cartel-enforcer");
        option.load(yaml);
        when(plugin.openActiveDialog(player)).thenCallRealMethod();
        assertTrue(plugin.followOptions.contains(option));
        assertFalse(plugin.openActiveDialog(player));
        verify(plugin, never()).configuredDialog(anyString());

        var other = mock(PlayerQuester.class);
        option.stageStart(quester, controller);
        option.stageStart(other, controller);
        option.stageEnd(quester, controller);
        assertEquals(Set.of(option), plugin.activeFollowOptions);
        assertFalse(plugin.openActiveDialog(player));
        verify(plugin).configuredDialog("cartel-enforcer");

        option.stageEnd(other, controller);
        assertTrue(plugin.activeFollowOptions.isEmpty());
        assertTrue(plugin.followOptions.contains(option));
        option.stageJoin(player, quester, controller);
        assertTrue(plugin.activeFollowOptions.contains(option));
        option.stageUnload(controller);
        assertTrue(plugin.activeFollowOptions.isEmpty());
    }

    @Test void absentOptionDoesNotFollowAnyNpc() {
        assertFalse(option.shouldSave());
        option.stageStart(quester, controller);
        option.tick();
        verifyNoInteractions(plugin.following);
    }
    @Test void questOptionFollowsTemporaryNpcAndEndsWithoutCompletingObjective() {
        enable();
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            option.stageStart(quester, controller);
            option.stageUpdated(quester, controller);
            verify(plugin.following).follow(npc, player, FollowOptions.defaults().withDoors(false).withRecovery(true, true, false));
            option.stageEnd(quester, controller);
            verify(plugin.following).release(npc);
            option.tick();
            verifyNoMoreInteractions(plugin.following);
            verify(controller, never()).finishStage(any());
        }
    }
    private void enableDialog(boolean soliciting) {
        var yaml = new YamlConfiguration();
        yaml.set("dialog", "cartel-enforcer");
        yaml.set("soliciting", soliciting);
        option.load(yaml);
        var world = mock(org.bukkit.World.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isValid()).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new org.bukkit.Location(world, 0, 64, 0));
        when(player.hasLineOfSight(player)).thenReturn(true);
        option.stageStart(quester, controller);
    }

    @Test void unsuccessfulStatusPublicationRetriesWithoutRepeatingASuccessfulUpdate() {
        enableDialog(true);
        var failure = new IllegalStateException("quest data unavailable");
        when(plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            doThrow(failure).doNothing().when(controller).updateObjective(quester, "solicitation", "READY");
            option.tick();
            verify(plugin.following).stop(npc);
            option.tick();
            option.tick();
            verify(controller, times(2)).updateObjective(quester, "solicitation", "READY");
            verify(plugin.following, times(2)).follow(eq(npc), eq(player), any());
        }
    }

    @Test void busyNpcCannotPublishReadinessOrOpenAnotherSessionsDialog() {
        enableDialog(true);
        Object other = new Object();
        assertTrue(plugin.leases.acquire(npc, other));
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            assertFalse(option.handleClick(player, npc));
            verify(controller, never()).updateObjective(any(), any(), any());
            enableDialog(false);
            assertFalse(option.openDialog(player));
            verify(plugin, never()).showDialog(any(), any());
            assertSame(other, plugin.leases.owner(npc));
        }
    }

    private NPCRegistry startWithNpc(MockedStatic<Bukkit> bukkit, MockedStatic<CitizensAPI> citizens) {
        enable();
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
        citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
        option.stageUpdated(quester, controller);
        assertNotNull(plugin.leases.owner(npc));
        return registry;
    }

    private NPC changeObjectiveNpc(MockedStatic<Bukkit> bukkit, NPCRegistry registry, PlayerQuester owner) {
        UUID id = UUID.randomUUID();
        Player body = mock(Player.class);
        NPC next = mock(NPC.class);
        when(next.isSpawned()).thenReturn(true);
        when(next.getEntity()).thenReturn(body);
        bukkit.when(() -> Bukkit.getEntity(id)).thenReturn(body);
        when(registry.getNPC(body)).thenReturn(next);
        when(controller.getData(owner, "npc", String.class)).thenReturn(id.toString());
        return next;
    }

    @Test void updatesDuringOrAfterUnloadCannotReacquireTheReleasedNpc() {
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            startWithNpc(bukkit, citizens);
            doAnswer(call -> {
                option.stageUpdated(quester, controller);
                return null;
            }).when(plugin.following).release(npc);
            option.stageUnload(controller);
            option.stageUpdated(quester, controller);
            assertEquals(0, option.activeSessionCount());
            assertFalse(plugin.activeFollowOptions.contains(option));
            assertTrue(plugin.leases.snapshot().isEmpty());
            verify(plugin.following).follow(eq(npc), eq(player), any());
        }
    }

    @Test void brokenQuestDataDoesNotStopAnotherPlayersFollowerAndCanRecover() {
        when(plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            var registry = startWithNpc(bukkit, citizens);
            var other = mock(PlayerQuester.class);
            var visitor = mock(Player.class);
            when(other.getPlayer()).thenReturn(Optional.of(visitor));
            when(visitor.isOnline()).thenReturn(true);
            when(controller.hasStarted(other)).thenReturn(true);
            NPC second = changeObjectiveNpc(bukkit, registry, other);
            var failure = new IllegalStateException("objective unavailable");
            when(controller.getData(quester, "npc", String.class)).thenThrow(failure).thenReturn(entityId.toString());
            option.stageStart(other, controller);
            option.tick();
            option.tick();
            verify(plugin.following, times(2)).follow(eq(second), eq(visitor), any());
            verify(plugin.following, times(2)).follow(eq(npc), eq(player), any());
            verify(plugin.getLogger()).log(any(), anyString(), same(failure));
            assertEquals(2, option.activeSessionCount());
            assertEquals(2, plugin.leases.snapshot().size());
            option.stopAll();
            assertTrue(plugin.leases.snapshot().isEmpty());
        }
    }

    @Test void questEndingDuringNpcHandoffCannotLeaveAnUntrackedFollower() {
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            var registry = startWithNpc(bukkit, citizens);
            NPC next = changeObjectiveNpc(bukkit, registry, quester);
            doAnswer(call -> {
                option.stageEnd(quester, controller);
                return null;
            }).when(plugin.following).release(npc);
            option.stageUpdated(quester, controller);
            assertEquals(0, option.activeSessionCount());
            assertTrue(plugin.leases.snapshot().isEmpty());
            verify(plugin.following, never()).follow(eq(next), any(), any());
        }
    }

    @Test void nestedReassignmentKeepsOnlyTheLatestNpcAndReleasesItAtStageEnd() {
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            var registry = startWithNpc(bukkit, citizens);
            NPC superseded = changeObjectiveNpc(bukkit, registry, quester);
            var latest = new java.util.concurrent.atomic.AtomicReference<NPC>();
            doAnswer(call -> {
                latest.set(changeObjectiveNpc(bukkit, registry, quester));
                option.stageUpdated(quester, controller);
                return null;
            }).when(plugin.following).release(npc);
            option.tick();
            assertEquals(Set.of(latest.get()), plugin.leases.snapshot().keySet());
            verify(plugin.following, never()).follow(eq(superseded), any(), any());
            verify(plugin.following).follow(eq(latest.get()), eq(player), any());
            option.stageEnd(quester, controller);
            verify(plugin.following).release(latest.get());
            assertTrue(plugin.leases.snapshot().isEmpty());
        }
    }

    @Test void removedObjectiveDataDuringNpcHandoffLeavesTheQuestWaiting() {
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            var registry = startWithNpc(bukkit, citizens);
            NPC next = changeObjectiveNpc(bukkit, registry, quester);
            doAnswer(call -> {
                when(controller.getData(quester, "npc", String.class)).thenReturn(null);
                return null;
            }).when(plugin.following).release(npc);
            option.tick();
            assertTrue(plugin.leases.snapshot().isEmpty());
            verify(plugin.following, never()).follow(eq(next), any(), any());
            NPC restored = changeObjectiveNpc(bukkit, registry, quester);
            option.tick();
            verify(plugin.following).follow(eq(restored), eq(player), any());
        }
    }

    @Test void clearingNpcDuringStatusPublicationDoesNotRestartReleasedPursuit() {
        enableDialog(true);
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            doAnswer(call -> {
                when(controller.getData(quester, "npc", String.class)).thenReturn(null);
                option.stageUpdated(quester, controller);
                return null;
            }).when(controller).updateObjective(quester, "solicitation", "READY");
            option.tick();
            verify(plugin.following).release(npc);
            verify(plugin.following, never()).follow(any(), any(), any());
            assertNull(plugin.leases.owner(npc));
        }
    }

    @Test void losingLeaseDuringClickPublicationSuppressesStaleDialog() {
        enableDialog(true);
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            doAnswer(call -> {
                plugin.leases.forceRelease(npc);
                return null;
            }).when(controller).updateObjective(quester, "solicitation", "READY");
            assertTrue(option.handleClick(player, npc));
            assertFalse(option.openDialog(player));
            verify(plugin, never()).showDialog(any(), any());
        }
    }

    @Test void solicitationCannotOverwriteNpcData() {
        var yaml = new YamlConfiguration();
        yaml.set("soliciting", true);
        yaml.set("status-data", "npc");
        assertThrows(IllegalArgumentException.class, () -> option.load(yaml));
    }

    @Test void missingOrMalformedNpcDataWaitsWithoutFollowing() {
        enable();
        when(controller.getData(quester, "npc", String.class)).thenReturn(null, "not-a-uuid");
        option.stageStart(quester, controller);
        option.tick();
        option.tick();
        verifyNoInteractions(plugin.following);
    }
    @Test void disablingPluginReleasesPursuitAndBlocksFurtherQuestUpdates() {
        enable();
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            option.stageStart(quester, controller);
            option.tick();
            assertTrue(plugin.activeFollowOptions.contains(option));
            when(plugin.isEnabled()).thenReturn(false);
            option.tick();
            verify(plugin.following).release(npc);
            assertTrue(plugin.activeFollowOptions.isEmpty());
            clearInvocations(plugin.following);
            option.stageUpdated(quester, controller);
            option.stageStart(quester, controller);
            option.tick();
            verifyNoInteractions(plugin.following);
        }
    }

    @Test void twoQuestersCannotStealTheSameNpc() {
        enable();
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        PlayerQuester other = mock(PlayerQuester.class);
        when(other.getPlayer()).thenReturn(Optional.of(player));
        when(controller.hasStarted(other)).thenReturn(true);
        when(controller.getData(other, "npc", String.class)).thenReturn(entityId.toString());
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            option.stageUpdated(quester, controller);
            option.stageUpdated(other, controller);
            verify(plugin.following, times(1)).follow(eq(npc), eq(player), any());
            option.stageEnd(other, controller);
            verify(plugin.following, never()).release(npc);
            option.stageEnd(quester, controller);
            verify(plugin.following).release(npc);
        }
    }

    @Test void unloadingObjectiveStopsFollowingAndUnregistersIt() {
        enable();
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            option.stageUpdated(quester, controller);
            option.stageUnload(controller);
            verify(plugin.following).release(npc);
            assertFalse(plugin.followOptions.contains(option));
            assertTrue(option.getStageController().isEmpty());
        }
    }

    @Test void serializationPreservesQuestMovementSettings() {
        enable();
        var yaml = new YamlConfiguration();
        option.save(yaml);
        assertTrue(yaml.getBoolean("enabled"));
        assertFalse(yaml.getBoolean("open-doors"));
        assertEquals("npc", yaml.getString("npc-data"));
        var copy = option.clone();
        var saved = new YamlConfiguration();
        copy.save(saved);
        assertEquals(yaml.saveToString(), saved.saveToString());
    }

    @Test void extendedSpeedDoorAndVehicleOptionsLoadAndSaveCleanly() {
        var yaml = new YamlConfiguration();
        yaml.set("enabled", true);
        yaml.set("walk-speed", 1.25);
        yaml.set("sprint-speed", 1.65);
        yaml.set("close-doors-delay-ticks", 30);
        yaml.set("mount-vehicles", true);
        option.load(yaml);
        assertEquals(1.25F, option.options().walkSpeed(), 0.001F);
        assertEquals(1.65F, option.options().sprintSpeed(), 0.001F);
        assertEquals(30, option.options().closeDoorsDelayTicks());
        assertTrue(option.options().mountVehicles());

        var saved = new YamlConfiguration();
        option.save(saved);
        assertEquals(30, saved.getInt("close-doors-delay-ticks"));
        assertTrue(saved.getBoolean("mount-vehicles"));
    }

    @Test void sharedDialogNameSurvivesSaveAndTracksReloadedDefinitions() {
        var yaml = new YamlConfiguration();
        yaml.set("dialog", "guide");
        option.load(yaml);
        var saved = new YamlConfiguration();
        option.clone().save(saved);
        assertEquals("guide", saved.getString("dialog"));

        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn("Alex");
        var config = new YamlConfiguration();
        when(plugin.getConfig()).thenReturn(config);
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            option.stageUpdated(quester, controller);
            assertFalse(option.openDialog(player));
            config.set("dialogs.guide.title", "Welcome {player}");
            config.set("dialogs.guide.actions", List.of(Map.of("label", "Help", "command", "/help")));
            assertTrue(option.openDialog(player));
            verify(plugin).showDialog(eq(player), argThat(d -> d.title().equals("Welcome Alex")));
            config.set("dialogs.guide.permission", "guide.read");
            assertFalse(option.openDialog(player));
            config.set("dialogs.guide", null);
            assertFalse(option.openDialog(player));
            verify(plugin, times(1)).showDialog(eq(player), any());
        }
    }

    @Test void clickingNpcOpensResolvedCartelEnforcerDialogAndNotifiesOtherPlayers() {
        var yaml = new YamlConfiguration();
        yaml.set("enabled", true);
        yaml.set("soliciting", true);
        yaml.set("dialog", "cartel-enforcer");
        yaml.set("other-player-message", "This NPC is busy with another player.");
        option.load(yaml);
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(player.isValid()).thenReturn(true);
        when(player.getName()).thenReturn("Sab");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new org.bukkit.Location(world, 0, 64, 0));
        when(player.hasLineOfSight(player)).thenReturn(true);
        when(npc.getName()).thenReturn("Cartel Enforcer");
        when(npc.getId()).thenReturn(9);
        when(controller.getData(quester, "drug", Object.class)).thenReturn("joint");
        var registry = mock(NPCRegistry.class);
        when(registry.getNPC(player)).thenReturn(npc);
        try (var bukkit = mockStatic(Bukkit.class); var citizens = mockStatic(CitizensAPI.class)) {
            bukkit.when(() -> Bukkit.getEntity(entityId)).thenReturn(player);
            citizens.when(CitizensAPI::getNPCRegistries).thenReturn(List.of(registry));
            option.stageStart(quester, controller);

            // Clicking while approaching triggers solicitation readiness and opens the resolved dialog
            assertTrue(option.handleClick(player, npc));
            verify(controller).updateObjective(quester, "solicitation", "READY");
            var dialogCaptor = org.mockito.ArgumentCaptor.forClass(NpcDialog.class);
            verify(plugin).showDialog(eq(player), dialogCaptor.capture());
            NpcDialog shown = dialogCaptor.getValue();
            assertEquals("Cartel enforcer", shown.title());
            assertTrue(shown.body().contains("Enforcer: I need joint."));
            assertEquals("/drugs guide joint recipe", shown.actions().getFirst().command());

            // Another player clicking the leased NPC gets the dialog's other-player-message
            Player other = mock(Player.class);
            when(other.getUniqueId()).thenReturn(UUID.randomUUID());
            assertTrue(option.handleClick(other, npc));
            verify(other).sendMessage(contains("The enforcer is here for someone else."));

            // Re-opening active dialog by command works while stage is active
            assertTrue(option.openDialog(player));
            verify(plugin, times(2)).showDialog(eq(player), any(NpcDialog.class));
        }
    }
}

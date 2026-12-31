package io.github.saboooor.lumifollow.quests;

import io.github.saboooor.lumifollow.FollowController;
import io.github.saboooor.lumifollow.LumiFollow;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LumiFollowCommandTest {
    private LumiFollowPlugin plugin;
    private LumiFollowCommand commandExecutor;
    private CommandSender sender;
    private Command command;
    private NpcLeases leases;

    @BeforeEach void setup() throws Exception {
        plugin = mock(LumiFollowPlugin.class);
        for (String name : List.of("followOptions", "stages")) {
            var field = LumiFollowPlugin.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(plugin, new HashSet<>());
        }
        var leaseField = LumiFollowPlugin.class.getDeclaredField("leases");
        leaseField.setAccessible(true);
        leases = new NpcLeases();
        leaseField.set(plugin, leases);
        plugin.following = mock(LumiFollow.class);
        when(plugin.releaseNpcLease(anyInt())).thenCallRealMethod();
        when(plugin.releaseAllLeases()).thenCallRealMethod();

        commandExecutor = new LumiFollowCommand(plugin);
        sender = mock(CommandSender.class);
        when(sender.hasPermission("lumifollow.admin")).thenReturn(true);
        command = mock(Command.class);
    }

    @Test void deniesExecutionAndTabCompleteWithoutPermission() {
        when(sender.hasPermission("lumifollow.admin")).thenReturn(false);
        assertTrue(commandExecutor.onCommand(sender, command, "lumifollow", new String[]{"reload"}));
        verify(plugin, never()).reloadPluginConfig();
        assertTrue(commandExecutor.onTabComplete(sender, command, "lumifollow", new String[]{""}).isEmpty());
    }

    @Test void reloadInvokesPluginReload() {
        when(plugin.reloadPluginConfig()).thenReturn(2);
        assertTrue(commandExecutor.onCommand(sender, command, "lumifollow", new String[]{"reload"}));
        verify(plugin).reloadPluginConfig();
        verify(sender).sendMessage(contains("2 escort profile(s)"));
    }

    @Test void statusDistinguishesFollowingLeadingAndWaitingAcrossWorlds() {
        NPC npc = mock(NPC.class);
        var body = mock(Player.class);
        var target = mock(Player.class);
        var controller = mock(FollowController.class);
        var world = mock(World.class);
        when(npc.isSpawned()).thenReturn(true);
        when(npc.getEntity()).thenReturn(body);
        when(body.isValid()).thenReturn(true);
        when(body.getWorld()).thenReturn(world);
        when(body.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(target.isOnline()).thenReturn(true);
        when(target.getName()).thenReturn("Alex");
        when(target.getLocation()).thenReturn(new Location(world, 3, 64, 4));
        when(controller.target()).thenReturn(target);
        leases.acquire(npc, new Object());
        when(plugin.following.controllers()).thenReturn(Map.of(npc, controller));

        commandExecutor.onCommand(sender, command, "lf", new String[]{"status"});
        verify(sender).sendMessage(contains("following §fAlex §7(5.0 blocks)"));
        when(controller.isLeading()).thenReturn(true);
        commandExecutor.onCommand(sender, command, "lf", new String[]{"status"});
        verify(sender).sendMessage(contains("leading §fAlex §7(5.0 blocks)"));
        when(controller.isWaiting()).thenReturn(true);
        var other = mock(World.class);
        when(target.getWorld()).thenReturn(other);
        when(target.getLocation()).thenReturn(new Location(other, 0, 64, 0));
        commandExecutor.onCommand(sender, command, "lf", new String[]{"status"});
        verify(sender).sendMessage(contains("waiting for §fAlex §7(different worlds)"));
        when(target.isOnline()).thenReturn(false);
        commandExecutor.onCommand(sender, command, "lf", new String[]{"status"});
        verify(sender).sendMessage(contains("waiting for §fAlex §7(offline)"));
    }

    @Test void statusOrdersUnavailableAndStoppedLeasesById() {
        NPC first = mock(NPC.class), second = mock(NPC.class);
        when(first.getId()).thenReturn(2);
        when(second.getId()).thenReturn(12);
        var body = mock(Player.class);
        when(body.isValid()).thenReturn(true);
        when(second.isSpawned()).thenReturn(true);
        when(second.getEntity()).thenReturn(body);
        leases.acquire(second, new Object());
        leases.acquire(first, new Object());
        commandExecutor.onCommand(sender, command, "lf", new String[0]);
        var order = inOrder(sender);
        order.verify(sender).sendMessage(matches(".*NPC #2 .*unavailable"));
        order.verify(sender).sendMessage(matches(".*NPC #12 .*stopped"));
        verify(first, never()).getEntity();
    }

    @Test void releaseAllDoesNotStopANewAssignmentCreatedByACancellationCallback() {
        NPC first = mock(NPC.class), second = mock(NPC.class);
        leases.acquire(first, new Object());
        leases.acquire(second, new Object());
        Object nextOwner = new Object();
        doAnswer(call -> {
            NPC reassigned = call.getArgument(0) == first ? second : first;
            leases.forceRelease(reassigned);
            assertTrue(leases.acquire(reassigned, nextOwner));
            return null;
        }).when(plugin.following).release(any());
        assertEquals(1, plugin.releaseAllLeases());
        verify(plugin.following).release(any());
        assertEquals(1, leases.snapshot().size());
        assertSame(nextOwner, leases.snapshot().values().iterator().next());
    }

    @Test void releaseFreesSpecificOrAllNpcLeases() {
        NPC npc = mock(NPC.class);
        when(npc.getId()).thenReturn(12);
        when(npc.getName()).thenReturn("Guard");
        leases.acquire(npc, new Object());

        assertEquals(List.of("all", "12"),
                commandExecutor.onTabComplete(sender, command, "lumifollow", new String[]{"release", ""}));

        assertTrue(commandExecutor.onCommand(sender, command, "lumifollow", new String[]{"release", "12"}));
        verify(plugin.following).release(npc);
        assertTrue(leases.snapshot().isEmpty());
    }

    @Test void pluginDescriptorLetsBukkitDispatchPlayerCommands() throws Exception {
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        try (var stream = getClass().getResourceAsStream("/plugin.yml")) {
            assertNotNull(stream);
            config.load(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
        }
        assertTrue(config.isConfigurationSection("commands.lumifollow"));
        assertFalse(config.isSet("commands.lumifollow.permission"));
        assertEquals("op", config.getString("permissions.lumifollow.admin.default"));
    }

    @Test void ordinaryPlayersCannotRunOrCompleteAdminCommands() {
        var player = mock(org.bukkit.entity.Player.class);
        for (String[] args : List.of(new String[0], new String[]{"status"}, new String[]{"reload"},
                new String[]{"release", "all"}, new String[]{"release", "7"})) {
            assertTrue(commandExecutor.onCommand(player, command, "lf", args));
        }
        verify(player, times(5)).sendMessage(contains("do not have permission"));
        verify(plugin, never()).reloadPluginConfig();
        verify(plugin, never()).releaseAllLeases();
        verify(plugin, never()).releaseNpcLease(anyInt());
        assertEquals(List.of("dialog", "close"), commandExecutor.onTabComplete(player, command, "lf", new String[]{""}));
        assertEquals(List.of("dialog"), commandExecutor.onTabComplete(player, command, "lf", new String[]{"D"}));
        assertTrue(commandExecutor.onTabComplete(player, command, "lf", new String[]{"release", ""}).isEmpty());
    }

    @Test void closeAndDialogSubcommandsWorkForPlayersWithoutAdminPermission() {
        org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
        when(player.hasPermission("lumifollow.admin")).thenReturn(false);
        assertTrue(commandExecutor.onCommand(player, command, "lumifollow", new String[]{"close"}));

        verify(player).closeDialog();
        when(plugin.openActiveDialog(player)).thenReturn(true);
        assertTrue(commandExecutor.onCommand(player, command, "lumifollow", new String[]{"dialog"}));
        verify(plugin).openActiveDialog(player);
    }
}


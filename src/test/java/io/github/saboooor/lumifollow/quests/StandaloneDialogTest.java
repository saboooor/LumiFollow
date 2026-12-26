package io.github.saboooor.lumifollow.quests;

import io.github.saboooor.lumifollow.NpcDialog;
import net.citizensnpcs.api.npc.MetadataStore;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandaloneDialogTest {
    private final LumiFollowPlugin plugin = mock(LumiFollowPlugin.class);
    private final YamlConfiguration config = new YamlConfiguration();
    private final NPC npc = mock(NPC.class);
    private final MetadataStore data = mock(MetadataStore.class);
    private final Player player = mock(Player.class);

    @BeforeEach void setup() {
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.handleNpcClick(player, npc)).thenCallRealMethod();
        when(plugin.configuredDialog(anyString())).thenCallRealMethod();
        when(npc.isSpawned()).thenReturn(true);
        when(npc.getId()).thenReturn(42);
        when(npc.data()).thenReturn(data);
        Player body = mock(Player.class);
        World world = mock(World.class);
        when(npc.getEntity()).thenReturn(body);
        when(body.isValid()).thenReturn(true);
        when(body.hasLineOfSight(player)).thenReturn(true);
        when(body.getWorld()).thenReturn(world);
        when(body.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(player.isOnline()).thenReturn(true);
        when(player.getName()).thenReturn("Alex");
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 1, 64, 0));
    }

    private void dialog(String key, String title) {
        config.set("dialogs." + key + ".title", title);
        config.set("dialogs." + key + ".actions", List.of(Map.of("label", "Info", "command", "/info")));
    }

    @Test void npcKeyTakesPriorityOverRoleAndResolvesPlaceholders() {
        dialog("role", "Role");
        config.set("dialogs.role.npc-role", "guide");
        when(data.get("lumidrugs-cartel-role")).thenReturn("guide");
        dialog("npc-42", "Hello {player} from {npc_id}");
        assertTrue(plugin.handleNpcClick(player, npc));
        verify(plugin).showDialog(eq(player), argThat(d -> d.title().equals("Hello Alex from 42")));
    }

    @Test void explicitNameTakesPriorityAndCannotFallThroughOnPermissionDenial() {
        dialog("npc-42", "Public");
        dialog("guide", "Private");
        config.set("dialogs.guide.permission", "guide.read");
        when(data.get("lumifollow-dialog")).thenReturn(" guide ");
        assertFalse(plugin.handleNpcClick(player, npc));
        verify(plugin, never()).showDialog(any(), any());
        when(player.hasPermission("guide.read")).thenReturn(true);
        assertTrue(plugin.handleNpcClick(player, npc));
        verify(plugin).showDialog(eq(player), argThat(d -> d.title().equals("Private")));
    }

    @Test void unknownExplicitNameDoesNotFallBackToAnUnrelatedDialog() {
        dialog("npc-42", "Public");
        when(data.get("lumifollow-dialog")).thenReturn("missing");
        assertFalse(plugin.handleNpcClick(player, npc));
        verify(plugin, never()).showDialog(any(), any());
    }

    @Test void malformedExplicitDialogDoesNotSubstituteABuiltInPreset() {
        config.set("dialogs.cartel-enforcer.title", "Missing actions");
        when(data.get("lumifollow-dialog")).thenReturn("cartel-enforcer");
        assertFalse(plugin.handleNpcClick(player, npc));
        verify(plugin, never()).showDialog(any(), any());
    }

    @Test void customRoleAndBuiltInNameStillWork() {
        dialog("guide", "Guide");
        config.set("dialogs.guide.npc-role", "helper");
        config.set("dialogs.guide.role-key", "town-role");
        when(data.get("town-role")).thenReturn("helper");
        assertTrue(plugin.handleNpcClick(player, npc));
        verify(plugin).showDialog(eq(player), argThat(d -> d.title().equals("Guide")));
        when(data.get("lumifollow-dialog")).thenReturn("cartel-buyer");
        when(player.hasPermission("drugs.cartel.sell")).thenReturn(true);
        assertTrue(plugin.handleNpcClick(player, npc));
        verify(plugin).showDialog(player, NpcDialog.cartelBuyer());
    }
}

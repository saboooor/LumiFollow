package io.github.saboooor.lumifollow;

import io.github.saboooor.lumifollow.NpcDialog.Button;
import io.github.saboooor.lumifollow.NpcDialog.Icon;
import io.papermc.paper.registry.data.dialog.DialogInstancesProvider;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NpcDialogTest {

    @Test
    void cartelEnforcerAndBuyerPresetsProvideExpectedDialogueAndActions() {
        NpcDialog enforcer = NpcDialog.preset("cartel-enforcer").resolve(Map.of("drug", "joint"));
        assertEquals("Cartel enforcer", enforcer.title());
        assertTrue(enforcer.body().contains("Enforcer: I need joint."));
        assertEquals(6, enforcer.actions().size());
        assertEquals("/drugs guide joint recipe", enforcer.actions().get(0).command());
        assertEquals("/drugs guide joint growing", enforcer.actions().get(1).command());
        assertEquals("/drugs learn joint", enforcer.actions().get(2).command());
        assertEquals("/drugs journal", enforcer.actions().get(3).command());
        assertEquals("/cartel locate", enforcer.actions().get(4).command());
        assertEquals("/cartel reject", enforcer.actions().get(5).command());
        assertEquals("/drugs guide close", enforcer.exit().command());

        NpcDialog buyer = NpcDialog.preset("cartel-buyer");
        assertNotNull(buyer);
        assertEquals("Cartel buyer", buyer.title());
        assertTrue(buyer.body().contains("Throw finished drugs near me to sell"));
        assertEquals(2, buyer.actions().size());
        assertEquals("/drugs contracts", buyer.actions().get(0).command());
        assertEquals("/drugs journal", buyer.actions().get(1).command());
        assertEquals("/drugs guide close", buyer.exit().command());
    }

    @Test
    void yamlSerializationRoundTripsPresetAndCustomDialogs() {
        var presetYaml = new YamlConfiguration();
        presetYaml.set("preset", "cartel-enforcer");
        NpcDialog fromPreset = NpcDialog.read(presetYaml);
        assertEquals(NpcDialog.cartelEnforcer(), fromPreset);

        NpcDialog custom = new NpcDialog(
                "Talk to {npc}",
                "Hello {player}, meet me in {world}.",
                List.of(new Button("Accept", "/quest accept {npc_id}", Icon.SHARED, "Start escort", 280, false)),
                new Button("Close", "/lumifollow close", Icon.CLOSE, "Close dialog", 200, false),
                2,
                false
        );
        var section = new YamlConfiguration();
        custom.write(section);
        NpcDialog loaded = NpcDialog.read(section);
        assertEquals(custom, loaded);

        NpcDialog resolved = loaded.resolve(Map.of("npc", "Guard", "player", "Sab", "world", "overworld", "npc_id", "7"));
        assertEquals("Talk to Guard", resolved.title());
        assertEquals("Hello Sab, meet me in overworld.", resolved.body());
        assertEquals("/quest accept 7", resolved.actions().getFirst().command());
    }

    @Test
    void paperDialogConversionBuildsExpectedBaseAndButtons() {
        NpcDialog dialog = NpcDialog.cartelEnforcer("joint");
        var provider = mock(DialogInstancesProvider.class);
        var baseBuilder = mock(io.papermc.paper.registry.data.dialog.DialogBase.Builder.class, RETURNS_SELF);
        var buttonBuilder = mock(io.papermc.paper.registry.data.dialog.ActionButton.Builder.class, RETURNS_SELF);
        when(provider.dialogBaseBuilder(any())).thenReturn(baseBuilder);
        when(provider.actionButtonBuilder(any())).thenReturn(buttonBuilder);

        try (var factory = mockStatic(DialogInstancesProvider.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialog.paperBase();
            NpcDialog.paperButton(dialog.actions().getFirst());
            verify(provider).dialogBaseBuilder(Component.text("Cartel enforcer"));
            verify(baseBuilder).canCloseWithEscape(true);
            verify(provider).staticAction(ClickEvent.runCommand("/drugs guide joint recipe"));
            verify(buttonBuilder).width(300);
        }
    }
}

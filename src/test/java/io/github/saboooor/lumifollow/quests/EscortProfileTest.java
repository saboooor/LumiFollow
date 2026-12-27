package io.github.saboooor.lumifollow.quests;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EscortProfileTest {
    YamlConfiguration config() {
        var yaml = new YamlConfiguration();
        yaml.set("npc-id", 7);
        yaml.set("destination-npc-id", 12);
        return yaml;
    }

    @Test void destinationNpcIdCanBeConfiguredDirectlyOrUnderDestination() {
        var yaml = config();
        var profile = EscortProfile.read(yaml);
        assertEquals(7, profile.npcId());
        assertTrue(profile.hasDestinationNpc());
        assertEquals(12, profile.destinationNpcId());

        var inlineDest = new YamlConfiguration();
        inlineDest.set("npc-id", 7);
        inlineDest.set("destination-npc-id", -1);
        inlineDest.set("destination", 15);
        var inlineProfile = EscortProfile.read(inlineDest);
        assertTrue(inlineProfile.hasDestinationNpc());
        assertEquals(15, inlineProfile.destinationNpcId());

        var nestedDest = new YamlConfiguration();
        nestedDest.set("npc-id", 7);
        nestedDest.set("destination.npc-id", 19);
        var nestedProfile = EscortProfile.read(nestedDest);
        assertTrue(nestedProfile.hasDestinationNpc());
        assertEquals(19, nestedProfile.destinationNpcId());

        var world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Location target = new Location(world, 10, 64, 20);
        assertTrue(profile.arrived(new Location(world, 12, 64, 20), target));
        assertFalse(profile.arrived(new Location(world, 20, 64, 20), target));
    }

    private YamlConfiguration coordinateConfig() {
        var yaml = new YamlConfiguration();
        yaml.set("npc-id", 7);
        yaml.set("destination.world", "world");
        yaml.set("destination.x", 10);
        yaml.set("destination.y", 64);
        yaml.set("destination.z", 20);
        return yaml;
    }

    @Test void coordinateDestinationStillWorksWhenConfigured() {
        var yaml = coordinateConfig();
        yaml.set("climbing", false);
        yaml.set("teleport-recovery", false);
        var profile = EscortProfile.read(yaml);
        var world = mock(World.class);
        when(world.getName()).thenReturn("world");
        assertTrue(profile.arrived(new Location(world, 10, 64, 20)));
        assertFalse(profile.arrived(new Location(world, 15, 64, 20)));
        when(world.getName()).thenReturn("other");
        assertFalse(profile.arrived(new Location(world, 10, 64, 20)));
        assertFalse(profile.options().climbing());
        assertFalse(profile.options().teleportRecovery());
        assertFalse(profile.options().openDoors());
        assertFalse(profile.options().crossWorld());
    }

    @Test void invalidCoordinateDestinationsAreRejected() {
        for (var invalid : new Object[][]{{"destination.x", Double.NaN},
                {"destination.world", ""}, {"destination.z", "not a number"}}) {
            var yaml = coordinateConfig();
            yaml.set((String) invalid[0], invalid[1]);
            assertThrows(IllegalArgumentException.class, () -> EscortProfile.read(yaml));
        }
    }

    @Test void invalidOrUnconfiguredRoutesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> EscortProfile.read(null));
        for (var invalid : new Object[][]{
                {"npc-id", -1},
                {"npc-id", 7.5},
                {"destination-npc-id", -1},
                {"destination-npc-id", 7},
                {"destination-npc-id", 12.5},
                {"destination-npc-id", 4294967308L},
                {"destination-npc-id", "not-a-number"},
                {"arrival-radius", 1},
                {"on-end", "INVALID_POLICY"}}) {
            var yaml = config();
            yaml.set((String) invalid[0], invalid[1]);
            assertThrows(IllegalArgumentException.class, () -> EscortProfile.read(yaml));
        }
    }

    @Test void escortLooksUpSharedDialogsBeforeBuiltInPresets() {
        var root = new YamlConfiguration();
        var route = root.createSection("escorts.route", config().getValues(false));
        route.set("dialog", "guide");
        root.set("dialogs.guide.preset", "cartel-enforcer");
        root.set("dialogs.guide.title", "Ask {npc} about {world}");
        root.set("dialogs.guide.permission", "guide.read");
        var shared = EscortProfile.read(route).dialog();
        assertEquals("Ask {npc} about {world}", shared.title());
        assertEquals("guide.read", shared.permission());
        route.set("dialog", "cartel-enforcer");
        assertEquals("Cartel enforcer", EscortProfile.read(route).dialog().title());
        root.set("dialogs.cartel-enforcer.preset", "cartel-enforcer");
        root.set("dialogs.cartel-enforcer.title", "Local override");
        assertEquals("Local override", EscortProfile.read(route).dialog().title());
        route.set("dialog", "missing");
        assertThrows(IllegalArgumentException.class, () -> EscortProfile.read(route));
    }

    @Test void readsExtendedLifecycleAndMovementOptionsWithoutHomeConfig() {
        var yaml = config();
        yaml.set("on-end", "return-home");
        yaml.set("clone-npc", true);
        yaml.set("fail-on-npc-death", true);
        yaml.set("death-branch", 3);
        yaml.set("walk-speed", 1.3);
        yaml.set("close-doors-delay-ticks", 40);
        yaml.set("mount-vehicles", true);
        var profile = EscortProfile.read(yaml);
        assertEquals(EscortProfile.EndPolicy.RETURN_HOME, profile.endPolicy());
        assertTrue(profile.cloneNpc());
        assertTrue(profile.failOnDeath());
        assertEquals(3, profile.failureBranch());
        assertEquals(1.3F, profile.options().walkSpeed(), 0.001F);
        assertEquals(40, profile.options().closeDoorsDelayTicks());
        assertTrue(profile.options().mountVehicles());
    }

    @Test void bundledConfigProfilesAllParseValidly() throws Exception {
        try (var stream = getClass().getClassLoader().getResourceAsStream("config.yml");
             var reader = new java.io.InputStreamReader(java.util.Objects.requireNonNull(stream), java.nio.charset.StandardCharsets.UTF_8)) {
            var bundled = YamlConfiguration.loadConfiguration(reader);
            var escorts = bundled.getConfigurationSection("escorts");
            assertNotNull(escorts);
            var example = escorts.getConfigurationSection("default");
            assertNotNull(example);
            // A fresh install must not take control of arbitrary Citizens NPCs.
            assertEquals(-1, example.get("npc-id"));
            assertEquals(-1, example.get("destination-npc-id"));
            assertThrows(IllegalArgumentException.class, () -> EscortProfile.read(example));

            example.set("npc-id", 7);
            example.set("destination-npc-id", 12);
            for (String key : escorts.getKeys(false)) {
                var section = escorts.getConfigurationSection(key);
                assertNotNull(section, key);
                assertFalse(section.isSet("home"), key + " should not define home");
                assertFalse(section.isSet("npc-skin"), key + " should not define npc-skin");
                assertFalse(section.isSet("npc-name"), key + " should not define npc-name");
                assertDoesNotThrow(() -> EscortProfile.read(section), "Profile " + key);
            }
        }
    }
}

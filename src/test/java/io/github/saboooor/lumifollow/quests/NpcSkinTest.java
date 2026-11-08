package io.github.saboooor.lumifollow.quests;

import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.trait.trait.MobType;
import net.citizensnpcs.trait.SkinTrait;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NpcSkinTest {
    @Test void absentOrBlankSkinPreservesCitizensConfiguration() {
        var config = new YamlConfiguration();
        assertNull(NpcSkin.read(config));
        config.set("npc-skin", "  ");
        assertNull(NpcSkin.read(config));
    }

    @Test void usernameAppliesOnceAndSkipsNonPlayerNpcs() {
        var config = new YamlConfiguration();
        config.set("npc-skin", " Notch ");
        var skin = NpcSkin.read(config);
        var npc = mock(NPC.class);
        var trait = mock(SkinTrait.class);
        var mobType = mock(MobType.class);
        when(npc.getOrAddTrait(MobType.class)).thenReturn(mobType);
        when(mobType.getType()).thenReturn(EntityType.PLAYER);
        when(npc.getOrAddTrait(SkinTrait.class)).thenReturn(trait);
        assertTrue(skin.apply(npc));
        verify(trait).setSkinName("Notch", true);
        when(trait.getSkinName()).thenReturn("notch");
        assertFalse(skin.apply(npc));
        verify(trait, times(1)).setSkinName(anyString(), anyBoolean());
        when(mobType.getType()).thenReturn(EntityType.VILLAGER);
        assertFalse(skin.apply(npc));
    }

    @Test void signedTextureUsesCitizensArgumentOrderAndUpdatesChangedData() {
        var config = new YamlConfiguration();
        config.set("npc-skin.name", "escort");
        config.set("npc-skin.texture", "texture-value");
        config.set("npc-skin.signature", "signature-value");
        var skin = NpcSkin.read(config);
        var npc = mock(NPC.class);
        var trait = mock(SkinTrait.class);
        var mobType = mock(MobType.class);
        when(npc.getOrAddTrait(MobType.class)).thenReturn(mobType);
        when(mobType.getType()).thenReturn(EntityType.PLAYER);
        when(npc.getOrAddTrait(SkinTrait.class)).thenReturn(trait);
        assertTrue(skin.apply(npc));
        verify(trait).setSkinPersistent("escort", "signature-value", "texture-value");
        when(trait.getSkinName()).thenReturn("escort");
        when(trait.getTexture()).thenReturn("texture-value");
        when(trait.getSignature()).thenReturn("signature-value");
        assertFalse(skin.apply(npc));
        when(trait.getTexture()).thenReturn("old-texture");
        assertTrue(skin.apply(npc));
    }

    @Test void malformedSkinIsRejected() {
        var config = new YamlConfiguration();
        config.set("npc-skin", 42);
        assertThrows(IllegalArgumentException.class, () -> NpcSkin.read(config));
        config.set("npc-skin", null);
        config.set("npc-skin.name", "escort");
        config.set("npc-skin.texture", "texture-value");
        assertThrows(IllegalArgumentException.class, () -> NpcSkin.read(config));
    }
}

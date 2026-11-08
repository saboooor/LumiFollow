package io.github.saboooor.lumifollow.quests;

import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.trait.trait.MobType;
import net.citizensnpcs.trait.SkinTrait;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;

/** Optional Citizens skin override; an absent setting leaves the NPC's skin alone. */
record NpcSkin(String name, String texture, String signature) {
    static NpcSkin read(ConfigurationSection profile) {
        Object value = profile.get("npc-skin");
        if (value == null) return null;
        if (value instanceof String name) {
            if (name.isBlank()) return null;
            return new NpcSkin(name.trim(), null, null);
        }
        if (!(value instanceof ConfigurationSection section))
            throw new IllegalArgumentException("npc-skin must be a username or a section with name, texture and signature");
        String name = section.getString("name", "").trim();
        String texture = section.getString("texture", "").trim();
        String signature = section.getString("signature", "").trim();
        if (name.isEmpty() || texture.isEmpty() || signature.isEmpty())
            throw new IllegalArgumentException("npc-skin requires non-empty name, texture and signature");
        return new NpcSkin(name, texture, signature);
    }

    /** Returns whether persistent NPC data changed. Safe to call repeatedly during resolution. */
    boolean apply(NPC npc) {
        if (npc.getOrAddTrait(MobType.class).getType() != EntityType.PLAYER) return false;
        SkinTrait trait = npc.getOrAddTrait(SkinTrait.class);
        if (texture == null) {
            if (name.equalsIgnoreCase(trait.getSkinName())) return false;
            trait.setSkinName(name, true);
        } else {
            if (name.equalsIgnoreCase(trait.getSkinName()) && texture.equals(trait.getTexture())
                    && signature.equals(trait.getSignature())) return false;
            trait.setSkinPersistent(name, signature, texture);
        }
        return true;
    }
}

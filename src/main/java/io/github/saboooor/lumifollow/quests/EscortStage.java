package io.github.saboooor.lumifollow.quests;

import fr.skytasul.quests.api.players.PlayerQuester;
import fr.skytasul.quests.api.quests.Quest;
import fr.skytasul.quests.api.quests.branches.QuestBranch;
import fr.skytasul.quests.api.quests.branches.QuestBranchesManager;
import fr.skytasul.quests.api.questers.Quester;
import fr.skytasul.quests.api.stages.*;
import io.github.saboooor.lumifollow.NpcDialog;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import java.util.*;

/** A normal BeautyQuests stage: follows only while this objective is active. */
public final class EscortStage extends AbstractStage {
    static final String DEFAULT_BUSY_MESSAGE = "§eYour escort NPC is unavailable or busy. This objective will wait.";
    static final String DEFAULT_DIED_MESSAGE = "§cYour escort NPC was killed!";

    final String profileName;
    private final LumiFollowPlugin plugin;
    private EscortProfile profile;
    private final Map<Quester, Session> sessions = new HashMap<>();
    private static final class Session {
        NPC npc;
        Location startLocation;
        boolean cloned;
        boolean waiting;
        boolean notified;
    }

    EscortStage(StageController controller, LumiFollowPlugin plugin, String profileName) {
        super(controller);
        this.plugin = plugin;
        this.profileName = profileName;
        // Never fail quest loading over a missing/invalid profile: log it and wait until it is configured.
        reloadProfile();
    }
    EscortProfile profile() { return profile; }
    int activeSessionCount() { return sessions.size(); }
    /** Re-resolves the profile; returns false (keeping the stage idle) when it is missing or invalid. */
    boolean reloadProfile() {
        EscortProfile next = null;
        try {
            next = plugin.profile(profileName);
        } catch (IllegalArgumentException ex) {
            if (plugin.getLogger() != null) {
                plugin.getLogger().warning(ex.getMessage() + " — escort stages using it will wait until it is"
                        + " configured and '/lumifollow reload' is run.");
            }
        }
        if (!Objects.equals(profile, next)) {
            for (Session session : List.copyOf(sessions.values())) {
                session.notified = false;
                if (session.npc == null) continue;
                if (next == null || profile == null || profile.npcId() != next.npcId()
                        || profile.cloneNpc() != next.cloneNpc()) {
                    // Release with the previous profile's end policy before changing assignments.
                    release(session);
                } else if (!profile.options().equals(next.options()) && plugin.leases.owner(session.npc) == session) {
                    // Controllers keep their original options. Keep the lease, clone and origin.
                    plugin.following.release(session.npc);
                }
            }
            profile = next;
        }
        return profile != null;
    }
    @Override public void load() { super.load(); plugin.stages.add(this); }
    @Override public void unload() { stopAll(); plugin.stages.remove(this); super.unload(); }
    @Override protected void serialize(ConfigurationSection section) {
        super.serialize(section);
        section.set("profile", profileName);
    }
    @Override public void started(Quester quester) {
        plugin.stages.add(this);
        sessions.computeIfAbsent(quester, ignored -> new Session());
    }
    @Override public void joined(Player player, Quester quester) {
        if (getController().hasStarted(quester)) started(quester);
    }
    @Override public void left(Player player, Quester quester) { ended(quester); }
    @Override public void ended(Quester quester) {
        Session session = sessions.remove(quester);
        if (session != null) release(session);
    }
    private void release(Session session) {
        if (session.npc != null) {
            boolean ownsLease = plugin.leases.release(session.npc, session);
            if (ownsLease) plugin.following.release(session.npc);
            if (session.cloned && plugin.leases.owner(session.npc) == null) {
                // An admin may have released the lease just before the stage ended.
                session.npc.destroy();
            } else if (ownsLease && !session.cloned) {
                returnNpcOnEnd(session);
            }
        }
        session.npc = null;
        session.startLocation = null;
        session.waiting = false;
        session.cloned = false;
    }
    private void returnNpcOnEnd(Session session) {
        if (profile == null || profile.endPolicy() == EscortProfile.EndPolicy.STAY || !session.npc.isSpawned()) return;
        Location destination = session.startLocation;
        if (destination == null) {
            destination = plugin.citizensHome(session.npc);
        }
        if (destination != null && destination.getWorld() != null) {
            session.npc.teleport(destination, TeleportCause.PLUGIN);
        }
    }
    void stopAll() {
        for (Session session : sessions.values()) release(session);
        sessions.clear();
    }
    void tick() {
        for (var entry : List.copyOf(sessions.entrySet())) {
            Quester quester = entry.getKey();
            Session session = entry.getValue();
            if (!getController().hasStarted(quester)) { ended(quester); continue; }
            Player player = quester instanceof PlayerQuester personal ? personal.getPlayer().orElse(null) : null;
            if (player == null || !player.isOnline() || player.isDead()) { release(session); continue; }
            if (profile == null) {
                if (!session.notified) {
                    player.sendMessage("§cThis escort is not configured yet (missing LumiFollow profile '"
                            + profileName + "'). Please contact an administrator.");
                    session.notified = true;
                }
                continue;
            }
            if (session.npc != null && profile.failOnDeath() && isDeadOrDespawned(session.npc)) {
                handleNpcDeath(quester, player);
                continue;
            }
            NPC npc = acquireTargetNpc(quester, session);
            if (sessions.get(quester) != session) continue;
            if (npc == null) {
                notifyBusyOnce(player, session);
                continue;
            }
            Location destination = null;
            if (profile.hasDestinationNpc() || profile.leadPlayer()) {
                destination = resolveDestinationLocation();
                if (sessions.get(quester) != session) continue;
                if (destination == null || destination.getWorld() == null) {
                    session.waiting = false;
                    plugin.following.stop(npc);
                    continue;
                }
            }
            session.notified = false;
            if (profile.leadPlayer()) {
                var leader = plugin.following.lead(npc, player, destination,
                        profile.options(), profile.maxPlayerDistance(), profile.resumePlayerDistance());
                if (leader.isLeading()) updateWaiting(session, player, leader.isWaiting());
            } else {
                session.waiting = false;
                plugin.following.follow(npc, player, profile.options());
            }
            if (profile.arrived(player.getLocation(), destination)
                    && profile.arrived(npc.getEntity().getLocation(), destination)
                    && matchesRequirements(player, false)) {
                ended(quester);
                finishStage(quester);
            }
        }
    }
    private void notifyBusyOnce(Player player, Session session) {
        if (!session.notified) {
            String busyMsg = plugin.npcBusyMessage();
            player.sendMessage(busyMsg != null ? busyMsg : DEFAULT_BUSY_MESSAGE);
            session.notified = true;
        }
    }
    private NPC acquireTargetNpc(Quester quester, Session session) {
        if (session.cloned) {
            if (profile.cloneNpc() && session.npc.isSpawned())
                return plugin.leases.acquire(session.npc, session) ? session.npc : null;
            release(session);
        }
        NPC existing = CitizensAPI.getNPCRegistry().getById(profile.npcId());
        if (existing == null || !existing.isSpawned()) {
            plugin.retryConfiguredNpcs();
            existing = CitizensAPI.getNPCRegistry().getById(profile.npcId());
        }
        if (session.npc != null && (profile.cloneNpc() || session.npc != existing)) release(session);
        if (existing == null || sessions.get(quester) != session) return null;
        if (!profile.cloneNpc()) {
            if (!existing.isSpawned()) return null;
            Location initialHome = session.npc == null ? snapshotHome(existing) : session.startLocation;
            if (!plugin.leases.acquire(existing, session)) return null;
            session.startLocation = initialHome;
            session.npc = existing;
            return existing;
        }
        NPC cloned = existing.clone();
        if (cloned == null) return null;
        // Citizens registers the clone immediately. Clone and spawn events can end the stage.
        try {
            if (!cloned.isSpawned()) {
                Location spawnLoc = snapshotHome(existing);
                if (spawnLoc == null || !cloned.spawn(spawnLoc)) return null;
            }
            if (!cloned.isSpawned() || sessions.get(quester) != session || !plugin.leases.acquire(cloned, session))
                return null;
            session.npc = cloned;
            session.cloned = true;
            return cloned;
        } finally {
            if (plugin.leases.owner(cloned) == null) cloned.destroy();
        }
    }
    private Location resolveDestinationLocation() {
        if (!profile.hasDestinationNpc()) {
            var world = org.bukkit.Bukkit.getWorld(profile.world());
            return world == null ? null : new Location(world, profile.x(), profile.y(), profile.z());
        }
        NPC destNpc = CitizensAPI.getNPCRegistry().getById(profile.destinationNpcId());
        if (destNpc == null || !destNpc.isSpawned()) {
            plugin.retryConfiguredNpcs();
            destNpc = CitizensAPI.getNPCRegistry().getById(profile.destinationNpcId());
        }
        if (destNpc == null || !destNpc.isSpawned()) return null;
        return snapshotLocation(destNpc);
    }
    private Location snapshotHome(NPC npc) {
        Location recorded = plugin.citizensHome(npc);
        return recorded != null ? recorded : snapshotLocation(npc);
    }
    static Location snapshotLocation(NPC npc) {
        if (npc == null) return null;
        if (npc.isSpawned() && npc.getEntity() != null && npc.getEntity().getLocation() != null) {
            Location cloned = npc.getEntity().getLocation().clone();
            return cloned != null ? cloned : npc.getEntity().getLocation();
        }
        return npc.getStoredLocation();
    }
    private static boolean isDeadOrDespawned(NPC npc) {
        if (!npc.isSpawned() || npc.getEntity() == null) return true;
        return npc.getEntity() instanceof LivingEntity living && living.isDead();
    }
    private void updateWaiting(Session session, Player player, boolean waiting) {
        if (session.waiting == waiting) return;
        session.waiting = waiting;
        String key = waiting ? "messages.lead-waiting" : "messages.lead-resumed";
        String message = plugin.getConfig().getString(key, "");
        if (message.isBlank()) return;
        String name = session.npc.getName();
        player.sendMessage(message.replace("{npc}", name == null || name.isBlank() ? "NPC " + profile.npcId() : name)
                .replace("{resume_distance}", Double.toString(profile.resumePlayerDistance())));
    }
    private void handleNpcDeath(Quester quester, Player player) {
        String diedMsg = plugin.npcDiedMessage();
        player.sendMessage(diedMsg != null ? diedMsg : DEFAULT_DIED_MESSAGE);
        ended(quester);
        QuestBranch currentBranch = getController().getBranch();
        if (currentBranch == null) return;
        if (profile.failureBranch() >= 0 && currentBranch.getManager() != null) {
            QuestBranchesManager manager = currentBranch.getManager();
            QuestBranch targetBranch = manager.getBranch(profile.failureBranch());
            if (targetBranch != null && !targetBranch.getRegularStages().isEmpty()) {
                targetBranch.setPlayerStage(quester, targetBranch.getRegularStage(0));
                return;
            }
        }
        Quest quest = currentBranch.getQuest();
        if (quest != null) {
            quest.cancelQuester(quester);
        }
    }
    @Override public String getDefaultDescription(StageDescriptionPlaceholdersContext context) {
        if (profile == null) return "Escort (profile '" + profileName + "' is not configured)";
        String formatted = plugin.formatStageDescription(profile);
        if (formatted != null) return formatted;
        if (profile.hasDestinationNpc()) {
            return "Escort NPC " + profile.npcId() + " to NPC " + profile.destinationNpcId();
        }
        return "Escort NPC " + profile.npcId() + " to " + profile.world() + " ("
                + profile.x() + ", " + profile.y() + ", " + profile.z() + ")";
    }
    boolean handleClick(Player clicker, NPC clicked) {
        if (profile == null || profile.dialog() == null || clicker == null || clicked == null || !clicked.isSpawned()) {
            return false;
        }
        NpcDialog dialog = profile.dialog();
        boolean matchedOtherQuester = false;
        for (var entry : List.copyOf(sessions.entrySet())) {
            Quester quester = entry.getKey();
            Session session = entry.getValue();
            if (!getController().hasStarted(quester)) continue;
            NPC npc = session.npc;
            if (npc == null || !npc.equals(clicked)) continue;
            Player owner = quester instanceof PlayerQuester personal ? personal.getPlayer().orElse(null) : null;
            if (owner == null || !(owner.equals(clicker) || Objects.equals(owner.getUniqueId(), clicker.getUniqueId()))) {
                matchedOtherQuester = true;
                continue;
            }
            if (!(npc.getEntity() instanceof LivingEntity living) || !living.isValid()
                    || !clicker.isOnline() || clicker.isDead()
                    || !clicker.getWorld().equals(living.getWorld())
                    || clicker.getLocation().distanceSquared(living.getLocation()) > 36
                    || !living.hasLineOfSight(clicker)
                    || !dialog.permits(clicker)) return false;
            showDialog(clicker, quester, npc, dialog);
            return true;
        }
        if (matchedOtherQuester) {
            if (dialog.otherPlayerMessage() != null && !dialog.otherPlayerMessage().isBlank()) {
                clicker.sendMessage(ChatColor.translateAlternateColorCodes('&', dialog.otherPlayerMessage()));
            }
            return true;
        }
        return false;
    }
    boolean openDialog(Player player) {
        if (profile == null || profile.dialog() == null || player == null || !player.isOnline() || player.isDead()) {
            return false;
        }
        NpcDialog dialog = profile.dialog();
        if (!dialog.permits(player)) return false;
        for (var entry : List.copyOf(sessions.entrySet())) {
            Quester quester = entry.getKey();
            Session session = entry.getValue();
            if (!getController().hasStarted(quester)) continue;
            Player owner = quester instanceof PlayerQuester personal ? personal.getPlayer().orElse(null) : null;
            if (owner != null && (owner.equals(player) || Objects.equals(owner.getUniqueId(), player.getUniqueId())) && session.npc != null) {
                showDialog(player, quester, session.npc, dialog);
                return true;
            }
        }
        return false;
    }
    private void showDialog(Player player, Quester quester, NPC npc, NpcDialog dialog) {
        String npcName = npc.getName() != null && !npc.getName().isBlank() ? npc.getName() : "NPC " + profile.npcId();
        Location destLoc = profile.hasDestinationNpc() ? resolveDestinationLocation() : null;
        String destWorld = profile.hasDestinationNpc()
                ? (destLoc != null && destLoc.getWorld() != null ? destLoc.getWorld().getName() : "unknown")
                : profile.world();
        String destX = profile.hasDestinationNpc() ? (destLoc != null ? Double.toString(destLoc.getX()) : "0.0") : Double.toString(profile.x());
        String destY = profile.hasDestinationNpc() ? (destLoc != null ? Double.toString(destLoc.getY()) : "0.0") : Double.toString(profile.y());
        String destZ = profile.hasDestinationNpc() ? (destLoc != null ? Double.toString(destLoc.getZ()) : "0.0") : Double.toString(profile.z());
        String destNpcName = destinationNpcName();
        String destinationText = profile.hasDestinationNpc()
                ? destNpcName
                : destWorld + " (" + destX + ", " + destY + ", " + destZ + ")";
        NpcDialog resolved = dialog.resolve(key -> switch (key) {
            case "player" -> player.getName();
            case "npc", "npc_name" -> npcName;
            case "npc_id" -> Integer.toString(profile.npcId());
            case "destination" -> destinationText;
            case "destination_npc", "destination_npc_name" -> destNpcName;
            case "destination_npc_id" -> profile.hasDestinationNpc() ? Integer.toString(profile.destinationNpcId()) : "";
            case "world" -> destWorld;
            case "x" -> destX;
            case "y" -> destY;
            case "z" -> destZ;
            default -> {
                Object val = getController().getData(quester, key, Object.class);
                yield val != null ? String.valueOf(val) : null;
            }
        });
        plugin.showDialog(player, resolved);
    }
    private String destinationNpcName() {
        if (!profile.hasDestinationNpc()) return "";
        try {
            NPC dest = CitizensAPI.getNPCRegistry().getById(profile.destinationNpcId());
            if (dest != null && dest.getName() != null && !dest.getName().isBlank()) {
                return dest.getName();
            }
        } catch (Throwable ignored) {}
        return "NPC " + profile.destinationNpcId();
    }
}

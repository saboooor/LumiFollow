package io.github.saboooor.lumifollow.quests;

import fr.skytasul.quests.api.players.PlayerQuester;
import fr.skytasul.quests.api.quests.Quest;
import fr.skytasul.quests.api.quests.branches.QuestBranch;
import fr.skytasul.quests.api.quests.branches.QuestBranchesManager;
import fr.skytasul.quests.api.questers.Quester;
import fr.skytasul.quests.api.stages.*;
import io.github.saboooor.lumifollow.FollowController;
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
    private boolean reloading, reloadRequested;
    private final Map<Quester, Session> sessions = new HashMap<>();
    private static final class Session extends QuestSession {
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
        // Releasing a Citizens path can request another reload. Finish changing every
        // session under the old end policy before reading the next configuration.
        if (reloading) {
            reloadRequested = true;
            return profile != null;
        }
        reloading = true;
        try {
            do {
                reloadRequested = false;
                refreshProfile();
            } while (reloadRequested);
        } finally {
            reloading = false;
        }
        return profile != null;
    }
    private void refreshProfile() {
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
                } else if (owns(session, session.npc)) {
                    // Keep the lease, clone and origin. Controllers retain their original options.
                    if (!profile.options().equals(next.options())) {
                        session.waiting = false;
                        plugin.following.release(session.npc);
                    } else if (!profile.samePath(next)) {
                        session.waiting = false;
                        plugin.following.stop(session.npc);
                    }
                }
            }
            profile = next;
        }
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
    private boolean owns(Session session, NPC npc) {
        return npc != null && session.npc == npc && plugin.leases.owner(npc) == session;
    }
    private boolean current(Quester quester, Session session, EscortProfile route) {
        return profile == route && sessions.get(quester) == session && getController().hasStarted(quester);
    }
    private boolean endForTransition(Quester quester, Session session, EscortProfile route, NPC npc) {
        if (!current(quester, session, route) || !owns(session, npc)) return false;
        ended(quester);
        // Cancelling a Citizens path may unload this stage or start a replacement escort.
        if (!plugin.stages.contains(this) || sessions.containsKey(quester) || !getController().hasStarted(quester))
            return false;
        if (profile == route) return true;
        // Still active, but the new route has its own arrival and failure conditions.
        started(quester);
        return false;
    }
    private void release(Session session) {
        NPC npc = session.npc;
        if (npc == null) return;
        Location origin = session.startLocation;
        boolean cloned = session.cloned;
        EscortProfile route = profile;
        // Detach before calling Citizens. A callback can end this session or reassign the NPC.
        session.npc = null;
        session.startLocation = null;
        session.waiting = false;
        session.cloned = false;
        boolean owned = plugin.leases.releaseAndStop(plugin, npc, session);
        if (plugin.leases.owner(npc) != null) return;
        try {
            if (cloned) {
                // An admin may have released the lease just before the stage ended.
                npc.destroy();
            } else if (owned) {
                returnNpcOnEnd(npc, origin, route);
            }
        } catch (RuntimeException failure) {
            String action = cloned ? "destroy a temporary NPC" : "return an NPC";
            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "Could not " + action + " for escort profile '" + profileName + "'.", failure);
        }
    }
    private static void returnNpcOnEnd(NPC npc, Location origin, EscortProfile route) {
        if (route == null || route.endPolicy() == EscortProfile.EndPolicy.STAY || !npc.isSpawned()) return;
        Location destination = null;
        if (route.endPolicy() == EscortProfile.EndPolicy.RETURN_HOME && route.home() != null) {
            destination = route.home().toBukkitLocation();
        }
        if (destination == null) destination = origin;
        if (destination != null && destination.getWorld() != null) {
            npc.teleport(destination, TeleportCause.PLUGIN);
        }
    }
    void stopAll() {
        var stopped = List.copyOf(sessions.values());
        sessions.clear();
        stopped.forEach(this::release);
    }
    void tick() {
        if (reloading) return;
        for (var entry : List.copyOf(sessions.entrySet())) {
            Quester quester = entry.getKey();
            Session session = entry.getValue();
            if (sessions.get(quester) != session) continue;
            session.update(plugin, profileName, () -> tickSession(quester, session));
        }
    }
    private void tickSession(Quester quester, Session session) {
        if (!getController().hasStarted(quester)) { ended(quester); return; }
        Player player = quester instanceof PlayerQuester personal ? personal.getPlayer().orElse(null) : null;
        if (player == null || !player.isOnline() || player.isDead()) { release(session); return; }
        EscortProfile route = profile;
        if (route == null) {
            if (!session.notified) {
                player.sendMessage("§cThis escort is not configured yet (missing LumiFollow profile '"
                        + profileName + "'). Please contact an administrator.");
                session.notified = true;
            }
            return;
        }
        if (route.failOnDeath() && owns(session, session.npc) && isDeadOrDespawned(session.npc)) {
            handleNpcDeath(quester, session, route, player);
            return;
        }
        NPC npc = acquireTargetNpc(quester, session, route);
        if (npc == null) {
            if (current(quester, session, route) && !session.notified) {
                String busyMsg = plugin.npcBusyMessage();
                player.sendMessage(busyMsg != null ? busyMsg : DEFAULT_BUSY_MESSAGE);
                session.notified = true;
            }
            return;
        }
        session.notified = false;
        FollowController leader = null;
        if (route.leadPlayer()) {
            org.bukkit.World world = org.bukkit.Bukkit.getWorld(route.world());
            if (world == null) {
                session.waiting = false;
                plugin.following.stop(npc);
                return;
            }
            leader = plugin.following.lead(npc, player, new Location(world, route.x(), route.y(), route.z()),
                    route.options(), route.maxPlayerDistance(), route.resumePlayerDistance());
        } else {
            session.waiting = false;
            plugin.following.follow(npc, player, route.options());
        }
        // Movement and requirement checks can end, replace or reconfigure the active escort.
        if (!current(quester, session, route) || !owns(session, npc) || !player.isOnline() || player.isDead()
                || !npc.isSpawned() || !(npc.getEntity() instanceof LivingEntity body) || !body.isValid() || body.isDead())
            return;
        if (leader != null && leader.isLeading()) updateWaiting(session, player, leader.isWaiting());
        if (!route.arrived(player.getLocation()) || !route.arrived(body.getLocation())
                || !matchesRequirements(player, false)) return;
        if (endForTransition(quester, session, route, npc)) finishStage(quester);
    }
    private NPC acquireTargetNpc(Quester quester, Session session, EscortProfile route) {
        if (session.cloned) {
            if (route.cloneNpc() && session.npc.isSpawned())
                return plugin.leases.acquire(session.npc, session) ? session.npc : null;
            release(session);
            if (!current(quester, session, route)) return null;
        }
        NPC existing = CitizensAPI.getNPCRegistry().getById(route.npcId());
        if (existing == null || !existing.isSpawned()) {
            plugin.retryConfiguredNpcs();
            if (!current(quester, session, route)) return null;
            existing = CitizensAPI.getNPCRegistry().getById(route.npcId());
        }
        if (session.npc != null && (route.cloneNpc() || !owns(session, existing))) {
            release(session);
            if (!current(quester, session, route)) return null;
        }
        if (existing == null) return null;
        if (!route.cloneNpc()) {
            if (!existing.isSpawned() || !plugin.leases.acquire(existing, session)) return null;
            if (session.npc == null) session.startLocation = snapshotLocation(existing);
            session.npc = existing;
            return existing;
        }
        NPC cloned = existing.clone();
        if (cloned == null) return null;
        // Citizens registers the clone immediately. Clone and spawn events can end the stage.
        try {
            if (!current(quester, session, route)) return null;
            if (!cloned.isSpawned()) {
                Location spawnLoc = route.home() != null ? route.home().toBukkitLocation() : null;
                if (spawnLoc == null) spawnLoc = snapshotLocation(existing);
                if (spawnLoc == null || !cloned.spawn(spawnLoc)) return null;
            }
            if (!cloned.isSpawned() || !current(quester, session, route) || !plugin.leases.acquire(cloned, session))
                return null;
            session.npc = cloned;
            session.cloned = true;
            return cloned;
        } finally {
            if (plugin.leases.owner(cloned) == null) cloned.destroy();
        }
    }
    private static Location snapshotLocation(NPC npc) {
        if (npc.isSpawned() && npc.getEntity() != null && npc.getEntity().getLocation() != null) {
            return npc.getEntity().getLocation().clone();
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
    private void handleNpcDeath(Quester quester, Session session, EscortProfile route, Player player) {
        NPC npc = session.npc;
        String diedMsg = plugin.npcDiedMessage();
        player.sendMessage(diedMsg != null ? diedMsg : DEFAULT_DIED_MESSAGE);
        if (!endForTransition(quester, session, route, npc)) return;
        QuestBranch currentBranch = getController().getBranch();
        if (currentBranch == null) return;
        if (route.failureBranch() >= 0 && currentBranch.getManager() != null) {
            QuestBranchesManager manager = currentBranch.getManager();
            QuestBranch targetBranch = manager.getBranch(route.failureBranch());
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
            if (npc != clicked || !owns(session, npc)) continue;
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
            if (owner != null && (owner.equals(player) || Objects.equals(owner.getUniqueId(), player.getUniqueId()))
                    && owns(session, session.npc) && session.npc.isSpawned()) {
                showDialog(player, quester, session.npc, dialog);
                return true;
            }
        }
        return false;
    }
    private void showDialog(Player player, Quester quester, NPC npc, NpcDialog dialog) {
        String npcName = npc.getName() != null && !npc.getName().isBlank() ? npc.getName() : "NPC " + profile.npcId();
        NpcDialog resolved = dialog.resolve(key -> switch (key) {
            case "player" -> player.getName();
            case "npc", "npc_name" -> npcName;
            case "npc_id" -> Integer.toString(profile.npcId());
            case "world" -> profile.world();
            case "x" -> Double.toString(profile.x());
            case "y" -> Double.toString(profile.y());
            case "z" -> Double.toString(profile.z());
            default -> {
                Object val = getController().getData(quester, key, Object.class);
                yield val != null ? String.valueOf(val) : null;
            }
        });
        plugin.showDialog(player, resolved);
    }
}

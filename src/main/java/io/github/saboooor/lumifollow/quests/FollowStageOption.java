package io.github.saboooor.lumifollow.quests;

import fr.skytasul.quests.api.players.PlayerQuester;
import fr.skytasul.quests.api.questers.Quester;
import fr.skytasul.quests.api.stages.*;
import fr.skytasul.quests.api.stages.creation.StageCreation;
import fr.skytasul.quests.api.stages.options.StageOption;
import io.github.saboooor.lumifollow.FollowOptions;
import io.github.saboooor.lumifollow.NpcDialog;
import io.github.saboooor.lumifollow.Solicitation;
import org.bukkit.ChatColor;
import org.bukkit.entity.LivingEntity;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.*;

/** Optional behavior on any quest objective; never advances or completes the objective. */
public final class FollowStageOption<T extends AbstractStage> extends StageOption<T> {
    private static final String CARTEL_STAGE_TYPE = "lumidrugs-cartel-delivery";

    private final LumiFollowPlugin plugin;
    private boolean enabled;
    private boolean soliciting;
    private double solicitationRadius = 3.5;
    private int approachTimeoutSeconds = 60;
    private String statusData = "solicitation";
    private String npcData = "npc";
    private FollowOptions options = FollowOptions.defaults().withRecovery(true, true, false);
    private NpcDialog dialog;
    private String dialogPreset;
    private boolean dialogSection;
    private boolean dialogDisabled;
    private final Map<Quester, Session> sessions = new HashMap<>();
    private static final class Session extends QuestSession { Solicitation solicitation; String published; }

    FollowStageOption(Class<? extends T> stageClass, LumiFollowPlugin plugin) {
        super(stageClass);
        this.plugin = plugin;
    }
    FollowOptions options() { return options; }
    int activeSessionCount() { return sessions.size(); }
    @Override public FollowStageOption<T> clone() {
        var copy = new FollowStageOption<T>(getStageClass(), plugin);
        copy.enabled = enabled;
        copy.soliciting = soliciting;
        copy.solicitationRadius = solicitationRadius;
        copy.approachTimeoutSeconds = approachTimeoutSeconds;
        copy.statusData = statusData;
        copy.npcData = npcData;
        copy.options = options;
        copy.dialog = dialog;
        copy.dialogPreset = dialogPreset;
        copy.dialogSection = dialogSection;
        copy.dialogDisabled = dialogDisabled;
        return copy;
    }
    @Override public String getName() { return "LumiFollow NPC following"; }
    @Override public void startEdition(StageCreation<T> creation) {
        enabled = !enabled;
    }
    @Override public boolean shouldSave() { return enabled; }
    @Override public void save(ConfigurationSection section) {
        FollowOptions defaults = FollowOptions.defaults();
        section.set("enabled", enabled);
        section.set("soliciting", soliciting);
        if (soliciting) {
            section.set("solicitation-radius", solicitationRadius);
            section.set("approach-timeout-seconds", approachTimeoutSeconds);
            section.set("status-data", statusData);
        }
        section.set("npc-data", npcData);
        section.set("open-doors", options.openDoors());
        if (options.closeDoorsDelayTicks() != defaults.closeDoorsDelayTicks()) {
            section.set("close-doors-delay-ticks", options.closeDoorsDelayTicks());
        }
        section.set("climbing", options.climbing());
        section.set("max-climb-height", options.maxClimbHeight());
        section.set("climb-timeout-ticks", options.climbTimeoutTicks());
        section.set("teleport-recovery", options.teleportRecovery());
        section.set("follow-teleports", options.followTeleports());
        section.set("cross-world", options.crossWorld());
        if (options.teleportSound() != defaults.teleportSound()) {
            section.set("teleport-sound", options.teleportSound());
        }
        if (options.mountVehicles() != defaults.mountVehicles()) {
            section.set("mount-vehicles", options.mountVehicles());
        }
        if (Float.compare(options.walkSpeed(), defaults.walkSpeed()) != 0) {
            section.set("walk-speed", options.walkSpeed());
        }
        if (Float.compare(options.sprintSpeed(), defaults.sprintSpeed()) != 0) {
            section.set("sprint-speed", options.sprintSpeed());
        }
        if (Double.compare(options.stopDistance(), defaults.stopDistance()) != 0) {
            section.set("stop-distance", options.stopDistance());
        }
        if (Float.compare(options.range(), defaults.range()) != 0) {
            section.set("range", options.range());
        }
        if (options.updatePathTicks() != defaults.updatePathTicks()) {
            section.set("update-path-ticks", options.updatePathTicks());
        }
        if (options.stationaryTicks() != defaults.stationaryTicks()) {
            section.set("stationary-ticks", options.stationaryTicks());
        }
        if (dialogDisabled) {
            section.set("dialog", false);
        } else if (dialogSection && dialog != null) {
            ConfigurationSection sub = section.createSection("dialog");
            if (dialogPreset != null) sub.set("preset", dialogPreset);
            dialog.write(sub);
        } else if (dialogPreset != null) {
            section.set("dialog", dialogPreset);
        }
    }
    @Override public void load(ConfigurationSection section) {
        enabled = section.getBoolean("enabled", true);
        soliciting = section.getBoolean("soliciting", false);
        solicitationRadius = section.getDouble("solicitation-radius", 3.5);
        approachTimeoutSeconds = section.getInt("approach-timeout-seconds", 60);
        statusData = section.getString("status-data", "solicitation");
        if (!Double.isFinite(solicitationRadius) || solicitationRadius <= 0 || approachTimeoutSeconds < 1
                || statusData == null || statusData.isBlank())
            throw new IllegalArgumentException("Invalid solicitation settings");
        npcData = section.getString("npc-data", "npc");
        if (npcData == null || npcData.isBlank()) throw new IllegalArgumentException("LumiFollow npc-data must not be blank");
        if (soliciting && statusData.equals(npcData))
            throw new IllegalArgumentException("LumiFollow status-data and npc-data must be different");
        options = FollowOptions.read(section, true, false);
        dialog = null;
        dialogPreset = null;
        dialogSection = false;
        dialogDisabled = false;
        if (section.isConfigurationSection("dialog")) {
            ConfigurationSection sub = section.getConfigurationSection("dialog");
            dialogPreset = sub != null && sub.isString("preset") ? sub.getString("preset") : null;
            dialog = NpcDialog.read(sub);
            dialogSection = true;
        } else if (section.isBoolean("dialog") && !section.getBoolean("dialog")) {
            dialogDisabled = true;
        } else if (section.isString("dialog")) {
            String raw = section.getString("dialog", "").trim();
            if (raw.equalsIgnoreCase("none") || raw.equalsIgnoreCase("false")) {
                dialogDisabled = true;
            } else if (!raw.isEmpty()) {
                // Resolve names when opened so plugin config reloads also update running quests.
                dialogPreset = raw;
            }
        }
    }
    @Override public void stageLoad(StageController controller) {
        super.stageLoad(controller);
        plugin.followOptions.add(this);
    }
    @Override public void stageUnload(StageController controller) {
        plugin.followOptions.remove(this);
        stopAll();
        super.stageUnload(controller);
    }
    private boolean acceptsUpdates(StageController controller) {
        return enabled && plugin.isEnabled() && plugin.followOptions.contains(this)
                && getStageController().orElse(null) == controller;
    }
    @Override public void stageStart(Quester quester, StageController controller) {
        if (!acceptsUpdates(controller)) return;
        if (sessions.isEmpty()) plugin.activeFollowOptions.add(this);
        sessions.computeIfAbsent(quester, ignored -> new Session());
    }
    @Override public void stageJoin(Player player, Quester quester, StageController controller) {
        if (controller.hasStarted(quester)) stageStart(quester, controller);
    }
    @Override public void stageEnd(Quester quester, StageController controller) {
        Session session = sessions.remove(quester);
        if (sessions.isEmpty()) plugin.activeFollowOptions.remove(this);
        if (session != null) release(session);
    }
    @Override public void stageLeave(Player player, Quester quester, StageController controller) { stageEnd(quester, controller); }
    @Override public void stageUpdated(Quester quester, StageController controller) {
        if (acceptsUpdates(controller) && controller.hasStarted(quester)) {
            stageStart(quester, controller);
            Session session = sessions.get(quester);
            if (session != null) session.update(plugin, npcData, () -> follow(quester, session, controller));
        }
    }
    private void release(Session session) {
        // Cancelling Citizens navigation can synchronously start another assignment.
        NPC npc = session.npc;
        session.npc = null;
        session.solicitation = null;
        session.published = null;
        if (npc != null && plugin.leases.release(npc, session)) plugin.following.release(npc);
    }
    void stopAll() {
        plugin.activeFollowOptions.remove(this);
        List<Session> stopped = List.copyOf(sessions.values());
        sessions.clear();
        stopped.forEach(this::release);
    }
    void tick() {
        StageController controller = getStageController().orElse(null);
        if (controller == null || !enabled || !plugin.isEnabled()) { stopAll(); return; }
        for (var entry : List.copyOf(sessions.entrySet())) {
            Quester quester = entry.getKey();
            Session session = entry.getValue();
            if (sessions.get(quester) != session) continue;
            session.update(plugin, npcData, () -> {
                if (!controller.hasStarted(quester)) stageEnd(quester, controller);
                else follow(quester, session, controller);
            });
        }
    }
    private void follow(Quester quester, Session session, StageController controller) {
        Player player = quester instanceof PlayerQuester personal ? personal.getPlayer().orElse(null) : null;
        if (player == null || !player.isOnline() || player.isDead()) { release(session); return; }
        String value = controller.getData(quester, npcData, String.class);
        NPC npc = resolve(value);
        if (session.npc != null && session.npc != npc) {
            release(session);
            if (!acceptsUpdates(controller) || sessions.get(quester) != session || session.npc != null
                    || !controller.hasStarted(quester) || !player.isOnline() || player.isDead()
                    || !Objects.equals(value, controller.getData(quester, npcData, String.class))) return;
        }
        if (npc == null || !npc.isSpawned() || !(npc.getEntity() instanceof LivingEntity living)) { release(session); return; }
        if (!plugin.leases.acquire(npc, session)) return;
        session.npc = npc;
        if (soliciting) {
            Solicitation.State state = updateSolicitation(quester, session, controller, living, player);
            if (!ownsNpc(quester, session, npc, controller)) return;
            if (state == Solicitation.State.TIMED_OUT) { plugin.following.stop(npc); return; }
        }
        plugin.following.follow(npc, player, options);
    }
    private Solicitation.State updateSolicitation(Quester quester, Session session, StageController controller,
                                                 LivingEntity living, Player player) {
        if (session.solicitation == null) session.solicitation = new Solicitation(solicitationRadius, approachTimeoutSeconds);
        Solicitation.State state = session.solicitation.update(living, player);
        // BeautyQuests can synchronously change the NPC or end the stage while publishing.
        if (!state.name().equals(session.published)) {
            Solicitation active = session.solicitation;
            String previous = session.published;
            session.published = state.name();
            try {
                controller.updateObjective(quester, statusData, session.published);
            } catch (RuntimeException failure) {
                // Allow a retry unless a nested update has already changed this assignment.
                if (session.solicitation == active && state.name().equals(session.published)) session.published = previous;
                throw failure;
            }
        }
        return state;
    }
    private boolean ownsNpc(Quester quester, Session session, NPC npc, StageController controller) {
        return sessions.get(quester) == session && session.npc == npc && plugin.leases.owner(npc) == session
                && controller.hasStarted(quester);
    }
    private NPC resolve(String value) {
        if (value == null) return null;
        UUID id;
        try { id = UUID.fromString(value); }
        catch (IllegalArgumentException ignored) { return null; }
        Entity entity = Bukkit.getEntity(id);
        if (entity == null) return null;
        // Temporary and named registries are supported as well as persistent Citizens NPCs.
        for (var registry : CitizensAPI.getNPCRegistries()) {
            NPC npc = registry.getNPC(entity);
            if (npc != null) return npc;
        }
        return null;
    }
    private NpcDialog effectiveDialog(StageController controller) {
        if (dialogDisabled) return null;
        if (dialogPreset != null && !dialogSection) return plugin.configuredDialog(dialogPreset);
        if (dialog != null) return dialog;
        if (controller.getStageType() != null && CARTEL_STAGE_TYPE.equals(controller.getStageType().getID())) {
            NpcDialog configured = plugin.configuredDialog("cartel-enforcer");
            return configured != null ? configured : NpcDialog.cartelEnforcer();
        }
        return null;
    }
    boolean handleClick(Player clicker, NPC clicked) {
        if (!enabled || !plugin.isEnabled() || clicker == null || clicked == null || !clicked.isSpawned()) return false;
        StageController controller = getStageController().orElse(null);
        if (controller == null) return false;
        NpcDialog activeDialog = effectiveDialog(controller);
        if (activeDialog == null) return false;

        boolean matchedOtherQuester = false;
        for (var entry : List.copyOf(sessions.entrySet())) {
            Quester quester = entry.getKey();
            Session session = entry.getValue();
            if (!controller.hasStarted(quester)) continue;
            NPC npc = session.npc != null ? session.npc : resolve(controller.getData(quester, npcData, String.class));
            if (npc != clicked) continue;
            Object lease = plugin.leases.owner(npc);
            if (lease != null && lease != session) continue;
            Player owner = quester instanceof PlayerQuester personal ? personal.getPlayer().orElse(null) : null;
            if (owner == null || !(owner.equals(clicker) || Objects.equals(owner.getUniqueId(), clicker.getUniqueId()))) {
                matchedOtherQuester = true;
                continue;
            }
            if (!(npc.getEntity() instanceof LivingEntity living) || !living.isValid()
                    || !clicker.isOnline() || clicker.isDead()
                    || !clicker.getWorld().equals(living.getWorld())
                    || clicker.getLocation().distanceSquared(living.getLocation()) > 36
                    || !living.hasLineOfSight(clicker)) return false;
            if (!plugin.leases.acquire(npc, session)) continue;
            session.npc = npc;
            if (soliciting) {
                Solicitation.State state = updateSolicitation(quester, session, controller, living, clicker);
                if (!ownsNpc(quester, session, npc, controller)) return true;
                if (state != Solicitation.State.READY) return false;
            }
            if (!activeDialog.permits(clicker)) return false;
            showDialog(clicker, quester, npc, controller, activeDialog);
            return true;
        }
        if (matchedOtherQuester) {
            if (activeDialog.otherPlayerMessage() != null && !activeDialog.otherPlayerMessage().isBlank()) {
                clicker.sendMessage(ChatColor.translateAlternateColorCodes('&', activeDialog.otherPlayerMessage()));
            }
            return true;
        }
        return false;
    }
    boolean openDialog(Player player) {
        if (!enabled || !plugin.isEnabled() || player == null || !player.isOnline() || player.isDead()) return false;
        StageController controller = getStageController().orElse(null);
        if (controller == null) return false;
        NpcDialog activeDialog = effectiveDialog(controller);
        if (activeDialog == null || !activeDialog.permits(player)) return false;
        for (var entry : List.copyOf(sessions.entrySet())) {
            Quester quester = entry.getKey();
            Session session = entry.getValue();
            if (!controller.hasStarted(quester)) continue;
            Player owner = quester instanceof PlayerQuester personal ? personal.getPlayer().orElse(null) : null;
            if (owner != null && owner.getUniqueId().equals(player.getUniqueId())) {
                if (soliciting && (session.solicitation == null || session.solicitation.state() != Solicitation.State.READY)) {
                    return false;
                }
                NPC npc = session.npc;
                if (npc == null || !npc.isSpawned() || plugin.leases.owner(npc) != session) continue;
                showDialog(player, quester, npc, controller, activeDialog);
                return true;
            }
        }
        return false;
    }
    private void showDialog(Player player, Quester quester, NPC npc, StageController controller, NpcDialog activeDialog) {
        String npcName = npc.getName() != null && !npc.getName().isBlank() ? npc.getName() : "NPC " + npc.getId();
        NpcDialog resolved = activeDialog.resolve(key -> switch (key) {
            case "player" -> player.getName();
            case "npc", "npc_name" -> npcName;
            case "npc_id" -> Integer.toString(npc.getId());
            default -> {
                Object val = controller.getData(quester, key, Object.class);
                yield val != null ? String.valueOf(val) : null;
            }
        });
        plugin.showDialog(player, resolved);
    }
}

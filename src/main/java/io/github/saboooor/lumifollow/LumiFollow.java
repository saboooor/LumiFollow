package io.github.saboooor.lumifollow;

import net.citizensnpcs.api.event.NPCLeftClickEvent;
import net.citizensnpcs.api.event.NPCRightClickEvent;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.plugin.Plugin;
import java.util.*;
import java.util.function.BiConsumer;

/** One service per owning plugin. All calls must run on the server main thread. */
public final class LumiFollow implements Listener, AutoCloseable {
    private final Plugin plugin;
    private final BiConsumer<Player, NpcDialog> dialogPresenter;
    private final Map<NPC, FollowController> controllers = new IdentityHashMap<>();
    private final Map<NPC, NpcDialog> dialogs = new IdentityHashMap<>();
    private boolean closed;
    private final Map<UUID, List<Runnable>> pendingTeleports = new HashMap<>();

    public LumiFollow(Plugin plugin) {
        this(plugin, (player, dialog) -> dialog.show(player));
    }

    public LumiFollow(Plugin plugin, BiConsumer<Player, NpcDialog> dialogPresenter) {
        this.plugin = Objects.requireNonNull(plugin);
        this.dialogPresenter = Objects.requireNonNull(dialogPresenter);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /** Returns the existing controller for this NPC; its original options remain in effect until released. */
    public FollowController controller(NPC npc, FollowOptions options) {
        if (closed) throw new IllegalStateException("Following service is closed");
        Objects.requireNonNull(npc);
        Objects.requireNonNull(options);
        return controllers.computeIfAbsent(npc, key -> new FollowController(plugin, key, options));
    }
    public FollowController follow(NPC npc, Player target, FollowOptions options) {
        FollowController controller = controller(npc, options);
        controller.follow(target);
        return controller;
    }
    public FollowController lead(NPC npc, Player player, org.bukkit.Location destination,
                                 FollowOptions options, double maxDistance, double resumeDistance) {
        FollowController controller = controller(npc, options);
        controller.lead(player, destination, maxDistance, resumeDistance);
        return controller;
    }
    public void stop(NPC npc) {
        FollowController controller = controllers.get(npc);
        if (controller != null) controller.stop();
    }
    /** Release before destroying an NPC. The library never destroys caller-owned NPCs. */
    public void release(NPC npc) {
        dialogs.remove(npc);
        FollowController controller = controllers.remove(npc);
        if (controller != null) controller.close();
    }
    /** Associates or clears a click dialog for this NPC until released. */
    public void dialog(NPC npc, NpcDialog dialog) {
        if (closed) throw new IllegalStateException("Following service is closed");
        Objects.requireNonNull(npc);
        if (dialog == null) dialogs.remove(npc);
        else dialogs.put(npc, dialog);
    }
    public NpcDialog dialog(NPC npc) {
        return dialogs.get(npc);
    }
    public boolean handleClick(Player clicker, NPC npc) {
        if (closed || clicker == null || npc == null || !npc.isSpawned()) return false;
        NpcDialog dialog = dialogs.get(npc);
        if (dialog == null) return false;
        FollowController controller = controllers.get(npc);
        if (controller != null && controller.target() != null
                && !controller.target().getUniqueId().equals(clicker.getUniqueId())) {
            if (dialog.otherPlayerMessage() != null && !dialog.otherPlayerMessage().isBlank()) {
                clicker.sendMessage(org.bukkit.ChatColor.translateAlternateColorCodes('&', dialog.otherPlayerMessage()));
            }
            return true;
        }
        if (!(npc.getEntity() instanceof LivingEntity living) || !living.isValid()
                || !clicker.isOnline() || clicker.isDead()
                || !clicker.getWorld().equals(living.getWorld())
                || clicker.getLocation().distanceSquared(living.getLocation()) > 36
                || !living.hasLineOfSight(clicker)
                || !dialog.permits(clicker)) return false;
        String npcName = npc.getName() != null ? npc.getName() : "NPC " + npc.getId();
        dialogPresenter.accept(clicker, dialog.resolve(key -> switch (key) {
            case "player" -> clicker.getName();
            case "npc", "npc_name" -> npcName;
            case "npc_id" -> Integer.toString(npc.getId());
            default -> null;
        }));
        return true;
    }
    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcRightClick(NPCRightClickEvent event) {
        if (handleClick(event.getClicker(), event.getNPC())) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcLeftClick(NPCLeftClickEvent event) {
        if (handleClick(event.getClicker(), event.getNPC())) event.setCancelled(true);
    }
    public Map<NPC, FollowController> controllers() {
        return Collections.unmodifiableMap(new IdentityHashMap<>(controllers));
    }
    // A failed Citizens callback on one NPC must not skip the rest of the event.
    private void dispatch(String action, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException failure) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Could not " + action + " an escort NPC.", failure);
        }
    }
    private void stopTarget(Player player) {
        for (FollowController controller : List.copyOf(controllers.values())) {
            if (controller.follows(player)) dispatch("stop", controller::stop);
        }
    }
    @EventHandler public void onQuit(PlayerQuitEvent event) { stopTarget(event.getPlayer()); }
    @EventHandler public void onDeath(PlayerDeathEvent event) { stopTarget(event.getEntity()); }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() != null) afterTeleport(event.getPlayer());
    }
    @EventHandler public void onWorldChange(PlayerChangedWorldEvent event) { afterTeleport(event.getPlayer()); }
    private void afterTeleport(Player player) {
        if (closed) return;
        List<Runnable> recoveries = controllers.values().stream()
                .filter(controller -> controller.follows(player) && !controller.isLeading()
                        && controller.options().followTeleports() && controller.options().teleportRecovery())
                .map(controller -> controller.deferredRecovery(player)).toList();
        if (recoveries.isEmpty()) return;
        // Share one task for teleport and world-change events, but keep the newest set of escorts.
        UUID id = player.getUniqueId();
        if (!pendingTeleports.containsKey(id)) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                List<Runnable> latest = pendingTeleports.remove(id);
                if (!closed && latest != null) latest.forEach(recovery -> dispatch("recover", recovery));
            });
        }
        pendingTeleports.put(id, recoveries);
    }
    @EventHandler(ignoreCancelled = true)
    public void onChunkUnload(ChunkUnloadEvent event) {
        for (FollowController controller : List.copyOf(controllers.values())) {
            dispatch("unload", () -> controller.onChunkUnload(event));
        }
    }
    @EventHandler public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin() == plugin || event.getPlugin().getName().equals("Citizens")) close();
    }
    @Override public void close() {
        if (closed) return;
        closed = true;
        for (FollowController controller : List.copyOf(controllers.values())) dispatch("release", controller::close);
        controllers.clear();
        dialogs.clear();
        pendingTeleports.clear();
        HandlerList.unregisterAll(this);
    }
}

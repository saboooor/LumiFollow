package io.github.saboooor.lumifollow;

import net.citizensnpcs.api.ai.Navigator;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import java.util.Objects;

/** Reusable follow session for a caller-owned Citizens NPC; stop pauses, close disposes. */
public final class FollowController implements AutoCloseable {
    private final Plugin plugin;
    private final NPC npc;
    private final FollowOptions options;
    private final WallClimber climber;
    private NavigationSettings settings;
    private BukkitTask task;
    private Player target;
    private Location destination;
    private double maxPlayerDistance, resumePlayerDistance;
    private boolean waiting, stopping;
    private boolean closed, climbing, waitingForWorld;
    private int retryTicks, stuckTicks, recoveryTicks;
    private long recoveryAttempt;
    private record PendingRecovery(Location from, Location landing) {}
    private PendingRecovery pendingRecovery;
    private Location lastLocation, previousTargetLocation;

    FollowController(Plugin plugin, NPC npc, FollowOptions options) {
        this.plugin = plugin;
        this.npc = npc;
        this.options = options;
        this.climber = new WallClimber(options);
    }
    public FollowOptions options() { return options; }
    public Player target() { return target; }
    public boolean isFollowing() { return target != null && !closed; }
    // Citizens navigates to a live entity. A reconnect has the same UUID but a different entity.
    boolean follows(Player player) { return target != null && target == player; }
    Runnable deferredRecovery(Player player) {
        NavigationSettings scheduledFor = settings;
        long scheduledAfter = recoveryAttempt;
        return () -> {
            if (closed || settings != scheduledFor || target != player || pendingRecovery != null
                    || recoveryAttempt != scheduledAfter) return;
            // A new player teleport can bypass an earlier cooldown. A tick that already
            // handled this move wins, even if the NPC teleport was cancelled.
            recoveryTicks = 0;
            recover();
        };
    }
    private boolean valid() {
        return npc.isSpawned() && npc.getEntity() instanceof LivingEntity living && living.isValid();
    }
    private LivingEntity entity() { return (LivingEntity) npc.getEntity(); }

    /** Starts or retargets one session. Repeated calls with the same player do not restart navigation. */
    public boolean follow(Player player) {
        Objects.requireNonNull(player);
        if (closed || stopping || !valid() || !player.isOnline() || player.isDead()) return false;
        if (!options.crossWorld() && !entity().getWorld().equals(player.getWorld())) {
            if (follows(player)) stop();
            return false;
        }
        if (follows(player) && task != null && !isLeading()) return true;
        return start(player, null);
    }
    private boolean start(Player player, Location route) {
        stop();
        if (closed || !valid() || !player.isOnline() || player.isDead()) return false;
        Navigator navigator = npc.getNavigator();
        NavigationSettings runSettings = new NavigationSettings(navigator.getDefaultParameters(), npc.data(),
                options, () -> !isLeading() && options.teleportRecovery() && recover());
        Location startLocation = player.getLocation();
        BukkitTask started = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (settings == runSettings) tick();
        }, 1L, 1L);
        target = player;
        destination = route;
        previousTargetLocation = startLocation;
        settings = runSettings;
        task = started;
        // setTarget fires synchronous Citizens events. A listener can stop or replace this run.
        try {
            runSettings.apply();
            if (!isLeading() && entity().getWorld().equals(startLocation.getWorld()))
                runSettings.navigate(() -> navigator.setTarget(player, false));
            return settings == runSettings;
        } catch (RuntimeException ex) {
            if (settings == runSettings) stop();
            throw ex;
        }
    }

    /** Leads a player to a fixed destination, waiting with hysteresis when they fall behind. */
    public boolean lead(Player player, Location destination, double maxDistance, double resumeDistance) {
        Objects.requireNonNull(destination);
        if (destination.getWorld() == null || !Double.isFinite(maxDistance) || maxDistance <= 0
                || !Double.isFinite(resumeDistance) || resumeDistance < 0 || resumeDistance >= maxDistance)
            throw new IllegalArgumentException("Lead distances require 0 <= resume < max");
        Objects.requireNonNull(player);
        if (closed || stopping || !valid() || !player.isOnline() || player.isDead()) return false;
        if (follows(player) && task != null && destination.equals(this.destination)
                && maxDistance == maxPlayerDistance && resumeDistance == resumePlayerDistance) return true;
        maxPlayerDistance = maxDistance;
        resumePlayerDistance = resumeDistance;
        return start(player, destination.clone());
    }
    public boolean isLeading() { return destination != null; }
    public boolean isWaiting() { return isLeading() && waiting; }
    private void tickLead() {
        Location here = entity().getLocation(), player = target.getLocation();
        Navigator navigator = npc.getNavigator();
        boolean sameWorld = here.getWorld().equals(player.getWorld()) && here.getWorld().equals(destination.getWorld());
        double limit = waiting ? resumePlayerDistance : maxPlayerDistance;
        waiting = !sameWorld || here.distanceSquared(player) > limit * limit;
        if (waiting || here.distanceSquared(destination) <= options.stopDistance() * options.stopDistance()) {
            NavigationSettings run = settings;
            navigator.cancelNavigation();
            if (settings != run || !valid()) return;
            entity().setVelocity(new Vector());
            retryTicks = 0;
            return;
        }
        if (++retryTicks >= options.updatePathTicks() || !navigator.isNavigating()) {
            retryTicks = 0;
            settings.navigate(() -> navigator.setTarget(destination));
        }
    }

    void tick() {
        if (closed || !valid() || target == null || !target.isOnline() || target.isDead()) { stop(); return; }
        if (isLeading()) { tickLead(); return; }
        if (recoveryTicks > 0) recoveryTicks--;
        if (options.openDoors() && options.closeDoorsDelayTicks() > 0) {
            climber.tickOpenedDoors(entity(), target, options.closeDoorsDelayTicks());
        }
        Location here = entity().getLocation(), goal = target.getLocation();
        if (pendingRecovery != null) {
            PendingRecovery pending = pendingRecovery;
            if (atLanding(here, pending.landing())) {
                pendingRecovery = null;
                resetAfterTeleport();
                finishRecovery(pending.from(), here);
                return;
            }
            if (recoveryTicks == 0) pendingRecovery = null;
        }
        if (lastLocation != null && !here.getWorld().equals(lastLocation.getWorld())) resetMotion();
        if (!here.getWorld().equals(goal.getWorld())) {
            if (!options.crossWorld()) { stop(); return; }
            if (!waitingForWorld) {
                waitingForWorld = true;
                NavigationSettings run = settings;
                Navigator navigator = npc.getNavigator();
                if (navigator.isNavigating()) navigator.cancelNavigation();
                if (settings != run || !valid()) return;
                resetMotion();
            }
            if (options.teleportRecovery()) recover();
            return;
        }
        if (waitingForWorld) {
            waitingForWorld = false;
            retryTicks = options.updatePathTicks() - 1;
        }
        double distance = here.distanceSquared(goal);
        if (options.mountVehicles()) {
            Entity vehicle = target.getVehicle();
            if (entity().isInsideVehicle() && (vehicle == null || !vehicle.isValid() || entity().getVehicle() != vehicle)) {
                if (!entity().leaveVehicle() || closed || target == null || !valid()) return;
            }
            if (vehicle != null && vehicle.isValid()) {
                if (entity().getVehicle() == vehicle) {
                    if (npc.getNavigator().isNavigating()) npc.getNavigator().cancelNavigation();
                    resetMotion();
                    previousTargetLocation = goal;
                    return;
                }
                double mountRange = Math.max(options.stopDistance() * 3.0, 5.0);
                if (distance <= mountRange * mountRange && vehicle.getPassengers().size() < 2) {
                    if (npc.getNavigator().isNavigating()) npc.getNavigator().cancelNavigation();
                    if (vehicle.addPassenger(entity())) {
                        resetMotion();
                        previousTargetLocation = goal;
                        return;
                    }
                }
            }
        }
        if (distance > options.range() * options.range() && options.teleportRecovery()) {
            recover();
            return;
        }
        if (distance <= options.stopDistance() * options.stopDistance()) {
            if (npc.getNavigator().isNavigating()) npc.getNavigator().cancelNavigation();
            resetMotion();
            previousTargetLocation = goal;
            return;
        }
        if (lastLocation != null && here.distanceSquared(lastLocation) < 0.09) {
            if (++stuckTicks >= 50 && options.teleportRecovery()) {
                stuckTicks = 0;
                recover();
                return;
            }
        } else { stuckTicks = 0; lastLocation = here.clone(); }
        boolean sprinting = !climbing && runningAway(here, previousTargetLocation, goal, target.isSprinting());
        previousTargetLocation = goal;
        float speed = sprinting ? options.sprintSpeed() : options.walkSpeed();
        Navigator navigator = npc.getNavigator();
        settings.speed(navigator.isNavigating() ? navigator.getLocalParameters() : null, speed);
        if (entity() instanceof Player body) body.setSprinting(sprinting);
        if (options.openDoors()) climber.openDoorsInWay(entity(), target);
        boolean wasClimbing = climbing;
        climbing = options.climbing() && climber.tick(entity(), target, options.maxClimbHeight(),
                options.climbTimeoutTicks(), navigator::cancelNavigation);
        if (!climbing && !navigator.isNavigating()) {
            climber.approachWhenNoPath(entity(), target, sprinting ? 0.235 : 0.18,
                    options.climbing() ? options.maxClimbHeight() : 0);
        }
        if (!climbing && (wasClimbing || ++retryTicks >= options.updatePathTicks())) {
            retryTicks = 0;
            if ((wasClimbing || !navigator.isNavigating()) && settings != null)
                settings.navigate(() -> navigator.setTarget(target, false));
        }
    }
    static boolean runningAway(Location pursuer, Location previous, Location current, boolean sprinting) {
        if (!sprinting || previous == null || !current.getWorld().equals(previous.getWorld())
                || !current.getWorld().equals(pursuer.getWorld())) return false;
        double dx = current.getX() - previous.getX(), dz = current.getZ() - previous.getZ();
        return dx * dx + dz * dz > 0.0001
                && dx * (current.getX() - pursuer.getX()) + dz * (current.getZ() - pursuer.getZ()) > 0;
    }
    private boolean recover() {
        if (recoveryTicks > 0 || target == null) return false;
        recoveryAttempt++;
        recoveryTicks = 20;
        return teleportCloser(target);
    }
    /** Returns true for immediate recovery. Deferred Citizens world changes are confirmed on a later follow tick. */
    public boolean teleportCloser(Player player) {
        if (pendingRecovery != null || isLeading() || closed || !valid() || player == null
                || !player.isOnline() || player.isDead() || !options.teleportRecovery()) return false;
        if (!options.crossWorld() && !entity().getWorld().equals(player.getWorld())) return false;
        // Citizens teleports the root vehicle and its passengers along with the NPC.
        NavigationSettings run = settings;
        LivingEntity body = entity();
        Entity vehicle = body.getVehicle();
        if (!body.getPassengers().isEmpty() || (vehicle != null && vehicle == player.getVehicle())) return false;
        Location origin = player.getLocation();
        Location safe = SafeLocations.findNear(origin, 4, 8);
        if (safe == null) safe = SafeLocations.findNear(origin, 2, 5);
        if (safe == null) return false;
        if (vehicle != null && (!body.leaveVehicle() || closed || settings != run || !valid() || entity() != body
                || body.isInsideVehicle() || !body.getPassengers().isEmpty())) return false;
        Location old = entity().getLocation();
        if (!teleport(safe)) {
            // Citizens may defer cross-world movement. Confirm arrival on a later tick
            // and let the normal recovery cooldown bound retries after cancellation.
            if (!closed && settings == run && target == player && !old.getWorld().equals(safe.getWorld())) {
                pendingRecovery = new PendingRecovery(old, safe);
                recoveryTicks = 20;
            }
            return false;
        }
        finishRecovery(old, safe);
        return true;
    }
    private void finishRecovery(Location old, Location safe) {
        if (options.teleportSound()) {
            old.getWorld().playSound(old, "minecraft:entity.enderman.teleport", 1F, 1F);
            safe.getWorld().playSound(safe, "minecraft:entity.enderman.teleport", 1F, 1F);
        }
        if (target != null && !isLeading() && target.getWorld().equals(safe.getWorld()))
            settings.navigate(() -> npc.getNavigator().setTarget(target, false));
    }
    /** Explicit caller-supplied destination; caller is responsible for its safety. */
    public boolean teleport(Location location) {
        if (closed || !valid() || location == null || location.getWorld() == null) return false;
        if (!options.crossWorld() && !entity().getWorld().equals(location.getWorld())) return false;
        NavigationSettings run = settings;
        LivingEntity body = entity();
        npc.getNavigator().cancelNavigation();
        if (closed || settings != run || !valid() || entity() != body) return false;
        npc.teleport(location, TeleportCause.PLUGIN);
        if (closed || settings != run || !valid() || !atLanding(entity().getLocation(), location)) return false;
        pendingRecovery = null;
        resetAfterTeleport();
        return true;
    }
    private static boolean atLanding(Location here, Location landing) {
        return here.getWorld().equals(landing.getWorld()) && here.distanceSquared(landing) <= 0.01;
    }
    private void resetAfterTeleport() {
        waitingForWorld = false;
        entity().setVelocity(new Vector());
        entity().setFallDistance(0);
        resetMotion();
    }
    void onChunkUnload(ChunkUnloadEvent event) {
        if (!isFollowing() || !valid()) return;
        Location location = entity().getLocation();
        if (location.getWorld().equals(event.getWorld()) && (location.getBlockX() >> 4) == event.getChunk().getX()
                && (location.getBlockZ() >> 4) == event.getChunk().getZ()) {
            NavigationSettings run = settings;
            if (!teleportCloser(target) && settings == run && pendingRecovery == null) stop();
        }
    }
    private void resetMotion() {
        climber.reset(); climbing = false; retryTicks = 0; stuckTicks = 0; lastLocation = null;
        if (settings != null) settings.speed(null, options.walkSpeed());
        if (valid() && entity() instanceof Player body) body.setSprinting(false);
    }
    public void stop() {
        if (stopping) return;
        stopping = true;
        try {
            stopNavigation();
        } finally {
            stopping = false;
        }
    }
    private void stopNavigation() {
        if (task != null) task.cancel();
        pendingRecovery = null;
        recoveryTicks = 0;
        waitingForWorld = false;
        task = null; target = null; previousTargetLocation = null; destination = null; waiting = false;
        NavigationSettings previous = settings;
        settings = null;
        if (previous != null) previous.restore();
        if (options.openDoors() && options.closeDoorsDelayTicks() > 0) {
            climber.closeAllOpenedDoors(valid() ? entity() : null);
        }
        if (options.mountVehicles() && valid() && entity().isInsideVehicle()) {
            entity().leaveVehicle();
        }
        resetMotion();
        if (npc.getNavigator() != null) npc.getNavigator().cancelNavigation();
    }
    @Override public void close() { if (!closed) { closed = true; stop(); } }
}

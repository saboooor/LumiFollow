package io.github.saboooor.lumifollow;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** A bounded velocity assist; Citizens remains responsible for ordinary navigation. */
final class WallClimber {
    private static final double[] DISTANCES = {0.0, 0.6, 1.2, 1.8, 2.4};
    private static final double[] OFFSETS = {0.0, -0.4, 0.4};
    private static final int[] HEIGHTS = {0, 1, -1};
    private final boolean openDoors, trackDoors;
    private final Map<Block, Integer> openedDoors = new LinkedHashMap<>();

    WallClimber(FollowOptions options) {
        openDoors = options.openDoors();
        trackDoors = options.closeDoorsDelayTicks() > 0;
    }

    private Location landing;
    private int ticks;
    private boolean exhausted;
    private boolean dropping;

    void reset() {
        landing = null;
        ticks = 0;
        exhausted = false;
        dropping = false;
    }

    void closeAllOpenedDoors(LivingEntity entity) {
        for (Block block : Set.copyOf(openedDoors.keySet())) {
            closeDoor(block, entity);
        }
        openedDoors.clear();
    }

    boolean tick(LivingEntity entity, Player target, int maxHeight, int timeoutTicks) {
        return tick(entity, target, maxHeight, timeoutTicks, () -> {});
    }

    boolean tick(LivingEntity entity, Player target, int maxHeight, int timeoutTicks, Runnable beforeMove) {
        Location here = entity.getLocation();
        if (!here.getWorld().equals(target.getWorld())) return false;

        if (dropping) {
            if (++ticks > timeoutTicks) {
                dropping = false;
                return false;
            }
            if (entity.isOnGround() && (ticks > 2 || here.getY() <= target.getLocation().getY() + 1.0)) {
                dropping = false;
                return false;
            }
            Vector step = target.getLocation().toVector().subtract(here.toVector()).setY(0);
            if (step.lengthSquared() > 0.01) step.normalize().multiply(0.2);
            beforeMove.run();
            Vector vel = entity.getVelocity();
            double vy = vel != null ? vel.getY() : 0.0;
            entity.setVelocity(new Vector(step.getX(), Math.min(vy, -0.1), step.getZ()));
            entity.setFallDistance(0);
            return true;
        }

        if (landing == null) {
            if (exhausted) {
                if (entity.isOnGround()) exhausted = false;
                return false;
            }
            Vector direction = target.getLocation().toVector().subtract(here.toVector()).setY(0);
            if (direction.lengthSquared() < 0.01) return false;
            direction.normalize();

            double dy = here.getY() - target.getLocation().getY();
            if (dy > 0.5) {
                Location stepLoc = here.clone().add(direction.clone().multiply(0.8));
                if (clear(stepLoc) && isSafeDrop(stepLoc, target.getLocation(), maxHeight)) {
                    dropping = true;
                    ticks = 0;
                    beforeMove.run();
                    entity.setVelocity(new Vector(direction.getX() * 0.22, -0.15, direction.getZ() * 0.22));
                    entity.setFallDistance(0);
                    return true;
                }
            }

            Location wall = here.clone().add(direction.clone().multiply(0.8));
            if (wall.getBlockX() == here.getBlockX() && wall.getBlockZ() == here.getBlockZ()) return false;
            if (!wall.getWorld().isChunkLoaded(wall.getBlockX() >> 4, wall.getBlockZ() >> 4)) return false;
            Block wallBlock = wall.getBlock();
            if (openDoors && (isOpenable(wallBlock) || isOpenable(wallBlock.getRelative(BlockFace.UP)))) {
                Block doorBlock = isOpenable(wallBlock) ? wallBlock : wallBlock.getRelative(BlockFace.UP);
                openAndTrack(doorBlock, entity);
                return false;
            }
            if (wallBlock.isPassable() || wallBlock.isLiquid()) return false;
            for (int height = 1; height <= maxHeight; height++) {
                Location candidate = new Location(here.getWorld(), wall.getBlockX() + 0.5,
                        here.getBlockY(), wall.getBlockZ() + 0.5);
                candidate.setY(here.getBlockY() + height);
                if (candidate.getY() + 2 >= here.getWorld().getMaxHeight()) break;
                if (clear(candidate) && !candidate.clone().subtract(0, 1, 0).getBlock().isPassable()
                        && !candidate.clone().subtract(0, 1, 0).getBlock().isLiquid()) {
                    landing = candidate.getBlock().getLocation().add(0.5, 0, 0.5);
                    ticks = 0;
                    break;
                }
            }
            if (landing == null) return false;
        }

        if (++ticks > timeoutTicks || !clear(landing)) {
            landing = null;
            exhausted = true;
            return false;
        }
        Vector across = landing.toVector().subtract(here.toVector()).setY(0);
        if (here.getY() >= landing.getY() && across.lengthSquared() < 0.16) {
            landing = null;
            exhausted = true;
            return false;
        }
        // Ascend beside the wall, then move over its edge. Never move through a ceiling.
        if (here.getY() < landing.getY() + 0.1) {
            if (!clear(here.clone().add(0, 0.35, 0))) {
                landing = null;
                exhausted = true;
                return false;
            }
            beforeMove.run();
            entity.setVelocity(new Vector(0, 0.25, 0));
        } else {
            if (across.lengthSquared() > 0.01) across.normalize().multiply(0.18);
            beforeMove.run();
            entity.setVelocity(across.setY(0.05));
        }
        entity.setFallDistance(0);
        return true;
    }

    void approachWhenNoPath(LivingEntity entity, Player target) {
        approachWhenNoPath(entity, target, 0.18);
    }

    void approachWhenNoPath(LivingEntity entity, Player target, double speed) {
        Location here = entity.getLocation();
        if (!here.getWorld().equals(target.getWorld())) return;
        Vector step = target.getLocation().toVector().subtract(here.toVector()).setY(0);
        double dy = here.getY() - target.getLocation().getY();
        if (step.lengthSquared() <= 6.25 && dy <= 1.5 && dy >= -1.5) return;
        if (step.lengthSquared() < 0.01) return;
        if (!entity.isOnGround() && dy <= 0.5) return;
        step.normalize().multiply(speed);
        Location next = here.clone().add(step);
        Location floor = next.clone().subtract(0, 0.1, 0);
        if (clear(next)) {
            Vector vel = entity.getVelocity();
            double vy = vel != null ? vel.getY() : 0.0;
            if (!floor.getBlock().isPassable() && !floor.getBlock().isLiquid()) {
                entity.setVelocity(step.setY(vy));
            } else if (dy > 0.5 && isSafeDrop(next, target.getLocation(), 16)) {
                entity.setVelocity(new Vector(step.getX(), Math.min(vy, -0.15), step.getZ()));
                entity.setFallDistance(0);
            }
        }
    }

    boolean isSafeDrop(Location next, Location targetLoc, int maxHeight) {
        Location floor = next.clone().subtract(0, 0.1, 0);
        if (!floor.getBlock().isPassable()) return false;
        int targetY = targetLoc.getBlockY();
        int maxDrop = Math.max(maxHeight, 16);
        int minY = Math.max(targetY - 2, next.getBlockY() - maxDrop);
        minY = Math.max(minY, next.getWorld().getMinHeight());
        for (int y = next.getBlockY() - 1; y >= minY; y--) {
            Location sample = new Location(next.getWorld(), next.getX(), y, next.getZ());
            if (!sample.getWorld().isChunkLoaded(sample.getBlockX() >> 4, sample.getBlockZ() >> 4)) return false;
            Block block = sample.getBlock();
            if (!block.isPassable()) {
                return !block.isLiquid() && isSafeBlock(block);
            }
        }
        return false;
    }

    private boolean isSafeBlock(Block block) {
        return switch (block.getType()) {
            case LAVA, FIRE, SOUL_FIRE, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE,
                    CACTUS, SWEET_BERRY_BUSH, POWDER_SNOW, WITHER_ROSE,
                    NETHER_PORTAL, END_PORTAL -> false;
            default -> true;
        };
    }

    private boolean clear(Location feet) {
        // Check the player's full width and height, including edges between blocks.
        for (double x : new double[]{-0.3, 0.3}) {
            for (double z : new double[]{-0.3, 0.3}) {
                for (double y : new double[]{0, 0.9, 1.8}) {
                    Location sample = feet.clone().add(x, y, z);
                    if (!sample.getWorld().isChunkLoaded(sample.getBlockX() >> 4, sample.getBlockZ() >> 4)
                            || !sample.getBlock().isPassable() || sample.getBlock().isLiquid()) return false;
                }
            }
        }
        return true;
    }

    boolean openDoorsInWay(LivingEntity entity, Player target) {
        Location here = entity.getLocation();
        if (!here.getWorld().equals(target.getWorld())) return false;
        Vector toTarget = target.getLocation().toVector().subtract(here.toVector()).setY(0);
        if (toTarget.lengthSquared() < 0.01) return false;
        Vector dir = toTarget.normalize();
        var world = here.getWorld();
        // Multiple samples often hit the same column. Deduplicate before asking Bukkit for blocks.
        long[] columns = new long[DISTANCES.length * OFFSETS.length];
        int count = 0;
        boolean openedAny = false;
        for (double dist : DISTANCES) {
            double centerX = here.getX() + dir.getX() * dist;
            double centerZ = here.getZ() + dir.getZ() * dist;
            for (double offset : OFFSETS) {
                int x = Location.locToBlock(centerX - dir.getZ() * offset);
                int z = Location.locToBlock(centerZ + dir.getX() * offset);
                long column = ((long) x << 32) | (z & 0xffffffffL);
                if (contains(columns, count, column)) continue;
                columns[count++] = column;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                for (int dy : HEIGHTS) {
                    Block block = world.getBlockAt(x, here.getBlockY() + dy, z);
                    if (openAndTrack(block, entity)) openedAny = true;
                }
            }
        }
        return openedAny;
    }

    private static boolean contains(long[] columns, int count, long column) {
        for (int i = 0; i < count; i++) {
            if (columns[i] == column) return true;
        }
        return false;
    }

    private boolean openAndTrack(Block block, LivingEntity entity) {
        if (!openDoor(block, entity)) return false;
        if (trackDoors) openedDoors.putIfAbsent(block, 0);
        return true;
    }

    void tickOpenedDoors(LivingEntity entity, Player target, int closeDelayTicks) {
        if (closeDelayTicks <= 0 || openedDoors.isEmpty()) return;
        Location entityLoc = entity != null ? entity.getLocation() : null;
        Location targetLoc = target != null ? target.getLocation() : null;
        Iterator<Map.Entry<Block, Integer>> iterator = openedDoors.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Block, Integer> entry = iterator.next();
            Block block = entry.getKey();
            int elapsed = entry.getValue() + 1;
            entry.setValue(elapsed);
            if (elapsed < closeDelayTicks) continue;
            Location doorLoc = block.getLocation();
            if (doorLoc != null) {
                if (entityLoc != null && entityLoc.getWorld().equals(doorLoc.getWorld())
                        && horizontalDistanceSquared(entityLoc, doorLoc) < 1.44) continue;
                if (targetLoc != null && targetLoc.getWorld().equals(doorLoc.getWorld())
                        && horizontalDistanceSquared(targetLoc, doorLoc) < 1.44) continue;
            }
            closeDoor(block, entity);
            iterator.remove();
        }
    }

    private static double horizontalDistanceSquared(Location a, Location b) {
        double dx = a.getX() - (b.getX() + 0.5);
        double dz = a.getZ() - (b.getZ() + 0.5);
        return dx * dx + dz * dz;
    }

    static boolean isOpenable(Block block) {
        if (block == null) return false;
        try {
            return block.getBlockData() instanceof Openable;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean openDoor(Block block, LivingEntity entity) {
        return setDoorState(block, entity, true);
    }

    static boolean closeDoor(Block block, LivingEntity entity) {
        return setDoorState(block, entity, false);
    }

    private static boolean setDoorState(Block block, LivingEntity entity, boolean open) {
        if (block == null) return false;
        try {
            if (block.getBlockData() instanceof Openable openable && openable.isOpen() != open) {
                openable.setOpen(open);
                block.setBlockData(openable, true);
                if (openable instanceof Door door) {
                    Block otherHalf = door.getHalf() == Bisected.Half.BOTTOM
                            ? block.getRelative(BlockFace.UP)
                            : block.getRelative(BlockFace.DOWN);
                    if (otherHalf != null && otherHalf.getBlockData() instanceof Openable other && other.isOpen() != open) {
                        other.setOpen(open);
                        otherHalf.setBlockData(other, true);
                        try {
                            otherHalf.getState().update();
                        } catch (Throwable ignored) {}
                    }
                }
                try {
                    block.getState().update();
                } catch (Throwable ignored) {}
                playDoorSound(entity, block, open);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void playDoorSound(LivingEntity entity, Block block, boolean open) {
        try {
            Material mat = block.getType();
            String name = mat != null ? mat.name() : "";
            Sound sound;
            if (name.contains("IRON_DOOR")) sound = open ? Sound.BLOCK_IRON_DOOR_OPEN : Sound.BLOCK_IRON_DOOR_CLOSE;
            else if (name.contains("IRON_TRAPDOOR")) sound = open ? Sound.BLOCK_IRON_TRAPDOOR_OPEN : Sound.BLOCK_IRON_TRAPDOOR_CLOSE;
            else if (name.contains("COPPER_DOOR")) sound = open ? Sound.BLOCK_COPPER_DOOR_OPEN : Sound.BLOCK_COPPER_DOOR_CLOSE;
            else if (name.contains("COPPER_TRAPDOOR")) sound = open ? Sound.BLOCK_COPPER_TRAPDOOR_OPEN : Sound.BLOCK_COPPER_TRAPDOOR_CLOSE;
            else if (name.contains("TRAPDOOR")) sound = open ? Sound.BLOCK_WOODEN_TRAPDOOR_OPEN : Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE;
            else if (name.contains("GATE")) sound = open ? Sound.BLOCK_FENCE_GATE_OPEN : Sound.BLOCK_FENCE_GATE_CLOSE;
            else sound = open ? Sound.BLOCK_WOODEN_DOOR_OPEN : Sound.BLOCK_WOODEN_DOOR_CLOSE;
            block.getWorld().playSound(block.getLocation().add(0.5, 0.5, 0.5), sound, 1.0f, 1.0f);
        } catch (Throwable ignored) {
        }
        if (entity != null && open) {
            try {
                entity.swingMainHand();
            } catch (Throwable ignored) {
            }
        }
    }
}

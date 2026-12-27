package io.github.saboooor.lumifollow.quests;

import io.github.saboooor.lumifollow.FollowOptions;
import io.github.saboooor.lumifollow.NpcDialog;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import java.util.Locale;

/** Validated configuration independent of whether the destination world or NPC is currently loaded. */
record EscortProfile(int npcId, int destinationNpcId, String world, double x, double y, double z,
                     double radius, FollowOptions options, EndPolicy endPolicy,
                     boolean cloneNpc, boolean failOnDeath,
                     int failureBranch, boolean leadPlayer, double maxPlayerDistance, double resumePlayerDistance,
                     NpcDialog dialog) {

    enum EndPolicy { STAY, RETURN_TO_START, RETURN_HOME }

    EscortProfile {
        if (!Double.isFinite(maxPlayerDistance) || !Double.isFinite(resumePlayerDistance)
                || resumePlayerDistance < 0 || maxPlayerDistance <= resumePlayerDistance)
            throw new IllegalArgumentException("Lead distances require 0 <= resume-player-distance < max-player-distance");
        boolean hasNpcDestination = destinationNpcId >= 0;
        boolean hasCoordDestination = world != null && !world.isBlank()
                && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
        if (npcId < 0 || (!hasNpcDestination && !hasCoordDestination)
                || (hasNpcDestination && destinationNpcId == npcId)
                || !Double.isFinite(radius) || radius <= 0
                || options == null || radius < options.stopDistance() || endPolicy == null)
            throw new IllegalArgumentException("Escort needs npc-id >= 0, a distinct destination NPC or coordinates, and arrival-radius >= stop distance");
    }

    EscortProfile(int npcId, int destinationNpcId, double radius, FollowOptions options) {
        this(npcId, destinationNpcId, null, 0, 0, 0, radius, options,
                EndPolicy.STAY, false, false, -1, false, 10, 7, null);
    }

    EscortProfile(int npcId, int destinationNpcId, double radius, FollowOptions options,
                  EndPolicy endPolicy, boolean cloneNpc, boolean failOnDeath, int failureBranch,
                  boolean leadPlayer, double maxPlayerDistance, double resumePlayerDistance, NpcDialog dialog) {
        this(npcId, destinationNpcId, null, 0, 0, 0, radius, options,
                endPolicy, cloneNpc, failOnDeath, failureBranch,
                leadPlayer, maxPlayerDistance, resumePlayerDistance, dialog);
    }

    EscortProfile(int npcId, String world, double x, double y, double z,
                  double radius, FollowOptions options, EndPolicy endPolicy,
                  boolean cloneNpc, boolean failOnDeath,
                  int failureBranch, boolean leadPlayer, double maxPlayerDistance, double resumePlayerDistance,
                  NpcDialog dialog) {
        this(npcId, -1, world, x, y, z, radius, options, endPolicy, cloneNpc, failOnDeath,
                failureBranch, leadPlayer, maxPlayerDistance, resumePlayerDistance, dialog);
    }

    EscortProfile(int npcId, String world, double x, double y, double z,
                  double radius, FollowOptions options, EndPolicy endPolicy,
                  boolean cloneNpc, boolean failOnDeath,
                  int failureBranch, boolean leadPlayer, double maxPlayerDistance, double resumePlayerDistance) {
        this(npcId, -1, world, x, y, z, radius, options, endPolicy, cloneNpc, failOnDeath,
                failureBranch, leadPlayer, maxPlayerDistance, resumePlayerDistance, null);
    }

    EscortProfile(int npcId, String world, double x, double y, double z, double radius,
                  FollowOptions options, EndPolicy endPolicy, boolean cloneNpc,
                  boolean failOnDeath, int failureBranch) {
        this(npcId, -1, world, x, y, z, radius, options, endPolicy, cloneNpc, failOnDeath,
                failureBranch, false, 10, 7, null);
    }

    EscortProfile(int npcId, String world, double x, double y, double z,
                  double radius, FollowOptions options) {
        this(npcId, world, x, y, z, radius, options, EndPolicy.STAY, false, false, -1);
    }

    boolean hasDestinationNpc() {
        return destinationNpcId >= 0;
    }

    static EscortProfile read(ConfigurationSection section) {
        if (section == null) throw new IllegalArgumentException("Unknown LumiFollow escort profile");
        int destNpcId = readDestinationNpcId(section);
        String destWorld = null;
        double destX = 0, destY = 0, destZ = 0;
        if (destNpcId < 0) {
            if (!section.isConfigurationSection("destination") || !section.isSet("destination.x")
                    || !section.isSet("destination.y") || !section.isSet("destination.z"))
                throw new IllegalArgumentException("Escort destination requires a destination NPC ID or world, x, y and z");
            for (String coordinate : new String[]{"x", "y", "z"}) {
                if (!(section.get("destination." + coordinate) instanceof Number))
                    throw new IllegalArgumentException("Escort destination coordinates must be numbers");
            }
            destWorld = section.getString("destination.world");
            destX = section.getDouble("destination.x");
            destY = section.getDouble("destination.y");
            destZ = section.getDouble("destination.z");
        }
        FollowOptions options = FollowOptions.read(section, false, false);
        String policyRaw = section.getString("on-end", "STAY");
        EndPolicy endPolicy;
        try {
            endPolicy = EndPolicy.valueOf(policyRaw.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid escort on-end policy: " + policyRaw);
        }
        boolean cloneNpc = section.getBoolean("clone-npc", false);
        int failureBranch = section.getInt("death-branch", -1);
        boolean failOnDeath = section.getBoolean("fail-on-npc-death", failureBranch >= 0);
        NpcDialog dialog = null;
        if (section.isConfigurationSection("dialog")) {
            dialog = NpcDialog.read(section.getConfigurationSection("dialog"));
        } else if (section.isString("dialog") && !section.getString("dialog", "").isBlank()) {
            String name = section.getString("dialog").trim();
            ConfigurationSection root = section.getRoot();
            ConfigurationSection shared = root == null ? null : root.getConfigurationSection("dialogs." + name);
            dialog = shared == null ? NpcDialog.preset(name) : NpcDialog.read(shared);
        }
        return new EscortProfile(readNpcId(section, "npc-id"), destNpcId, destWorld,
                destX, destY, destZ, section.getDouble("arrival-radius", 4),
                options, endPolicy, cloneNpc, failOnDeath, failureBranch,
                section.getBoolean("lead-player", false), section.getDouble("max-player-distance", 10),
                section.getDouble("resume-player-distance", 7), dialog);
    }

    static int readDestinationNpcId(ConfigurationSection section) {
        int id = readNpcId(section, "destination-npc-id");
        if (id >= 0) return id;
        return readNpcId(section, section.isConfigurationSection("destination") ? "destination.npc-id" : "destination");
    }

    static int readNpcId(ConfigurationSection section, String key) {
        if (!section.isSet(key)) return -1;
        if (!(section.get(key) instanceof Number id) || id.doubleValue() != id.intValue())
            throw new IllegalArgumentException("Escort " + key + " must be an integer");
        return id.intValue();
    }

    boolean arrived(Location location, Location destination) {
        if (!hasDestinationNpc()) return arrived(location);
        if (location == null || destination == null
                || location.getWorld() == null || destination.getWorld() == null
                || !location.getWorld().equals(destination.getWorld())) return false;
        double dx = location.getX() - destination.getX();
        double dy = location.getY() - destination.getY();
        double dz = location.getZ() - destination.getZ();
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    boolean arrived(Location location) {
        if (hasDestinationNpc() || location == null || location.getWorld() == null
                || world == null || !world.equals(location.getWorld().getName())) return false;
        double dx = location.getX() - x, dy = location.getY() - y, dz = location.getZ() - z;
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }
}

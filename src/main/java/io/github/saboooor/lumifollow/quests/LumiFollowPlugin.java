package io.github.saboooor.lumifollow.quests;

import fr.skytasul.quests.api.QuestsAPI;
import fr.skytasul.quests.api.stages.*;
import fr.skytasul.quests.api.stages.options.*;
import fr.skytasul.quests.api.stages.creation.StageCreation;
import fr.skytasul.quests.api.stages.creation.StageGuiLine;
import io.github.saboooor.lumifollow.LumiFollow;
import io.github.saboooor.lumifollow.NpcDialog;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.event.CitizensEnableEvent;
import net.citizensnpcs.api.event.CitizensReloadEvent;
import net.citizensnpcs.api.event.NPCLeftClickEvent;
import net.citizensnpcs.api.event.NPCRightClickEvent;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import java.util.*;

public final class LumiFollowPlugin extends JavaPlugin implements Listener {
    static final String DEFAULT_ROLE_KEY = "lumidrugs-cartel-role";
    final Set<EscortStage> stages = Collections.newSetFromMap(new IdentityHashMap<>());
    final Set<FollowStageOption<?>> followOptions = Collections.newSetFromMap(new IdentityHashMap<>());
    // BeautyQuests loads this option for every stage. Dispatch only to options with questers.
    final Set<FollowStageOption<?>> activeFollowOptions = Collections.newSetFromMap(new IdentityHashMap<>());
    final NpcLeases leases = new NpcLeases();
    private final Map<Integer, Location> citizensHomes = new HashMap<>();
    LumiFollow following;
    private int lastNpcRetryTick = -1;
    private BukkitTask task;

    @Override public void onEnable() {
        saveDefaultConfig();
        following = new LumiFollow(this, this::showDialog);
        getServer().getPluginManager().registerEvents(this, this);
        ensureConfiguredNpcs();
        PluginCommand command = getCommand("lumifollow");
        if (command != null) {
            LumiFollowCommand executor = new LumiFollowCommand(this);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }
        registerFollowOption();
        QuestsAPI.getAPI().getStages().register(new StageType<>("lumi-follow", EscortStage.class,
                "LumiFollow escort", (section, controller) -> new EscortStage(controller, this,
                        section.getString("profile", "default")), new ItemStack(Material.LEAD),
                context -> new StageCreation<EscortStage>(context) {
                    private static final int SLOT_PROFILE = 6;
                    private String profile = "default";
                    @Override public void setupLine(StageGuiLine line) {
                        super.setupLine(line);
                        line.setItem(SLOT_PROFILE, new ItemStack(Material.NAME_TAG), event -> {
                            List<String> profiles = availableProfiles();
                            if (!profiles.isEmpty()) {
                                int current = profiles.indexOf(profile);
                                int delta = event.getClick() != null && event.getClick().isRightClick() ? -1 : 1;
                                int next = Math.floorMod(current + delta, profiles.size());
                                profile = profiles.get(next);
                            }
                            line.refreshItemLoreOptionValue(SLOT_PROFILE, profile);
                            if (event.getPlayer() != null) {
                                event.getPlayer().sendMessage("§aSelected LumiFollow escort profile: §e" + profile);
                            }
                        });
                        line.refreshItemLoreOptionValue(SLOT_PROFILE, profile);
                    }
                    @Override public void edit(EscortStage stage) {
                        super.edit(stage);
                        profile = stage.profileName;
                        if (getLine() != null) {
                            getLine().refreshItemLoreOptionValue(SLOT_PROFILE, profile);
                        }
                    }
                    @Override protected EscortStage finishStage(StageController controller) {
                        return new EscortStage(controller, LumiFollowPlugin.this, profile);
                    }
                }));
        task = getServer().getScheduler().runTaskTimer(this, () -> {
            for (FollowStageOption<?> option : List.copyOf(activeFollowOptions)) {
                try { option.tick(); }
                catch (RuntimeException exception) {
                    option.stopAll();
                    getLogger().log(java.util.logging.Level.SEVERE, "Quest following failed", exception);
                }
            }
            for (EscortStage stage : List.copyOf(stages)) {
                try { stage.tick(); }
                catch (RuntimeException exception) {
                    stage.stopAll();
                    getLogger().log(java.util.logging.Level.SEVERE, "Escort failed: " + stage.profileName, exception);
                }
            }
        }, 1L, 10L);
        getLogger().info("Registered BeautyQuests lumi-follow stage and objective option. Configure following in quest YAML; escort routes in config.yml.");
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    void registerFollowOption() {
        QuestsAPI.getAPI().getStages().autoRegisterOption(new StageOptionAutoRegister() {
            @Override public boolean appliesTo(StageType<?> type) { return true; }
            @Override public <T extends AbstractStage> StageOptionCreator<T> createOptionCreator(StageType<T> type) {
                return StageOptionCreator.create("lumi-follow", FollowStageOption.class,
                        () -> new FollowStageOption<>(type.getStageClass(), LumiFollowPlugin.this));
            }
        });
    }
    List<String> availableProfiles() {
        ConfigurationSection section = getConfig().getConfigurationSection("escorts");
        if (section == null) return List.of("default");
        List<String> keys = new ArrayList<>(section.getKeys(false));
        Collections.sort(keys);
        return keys.isEmpty() ? List.of("default") : keys;
    }
    int reloadPluginConfig() {
        reloadConfig();
        ensureConfiguredNpcs();
        ConfigurationSection section = getConfig().getConfigurationSection("escorts");
        int validCount = 0;
        if (section != null) {
            for (String key : section.getKeys(false)) {
                ConfigurationSection sub = section.getConfigurationSection(key);
                if (sub != null && sub.getInt("npc-id", -1) >= 0) {
                    try {
                        EscortProfile.read(sub);
                        validCount++;
                    } catch (IllegalArgumentException ex) {
                        getLogger().warning("Skipping invalid escort profile '" + key + "': " + ex.getMessage());
                    }
                }
            }
        }
        for (EscortStage stage : List.copyOf(stages)) {
            stage.reloadProfile();
        }
        return validCount;
    }
    @EventHandler public void onCitizensEnable(CitizensEnableEvent event) {
        ensureConfiguredNpcs();
    }
    @EventHandler public void onCitizensReload(CitizensReloadEvent event) {
        citizensHomes.clear();
        ensureConfiguredNpcs();
    }
    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcRightClick(NPCRightClickEvent event) {
        if (handleNpcClick(event.getClicker(), event.getNPC())) {
            event.setCancelled(true);
        }
    }
    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcLeftClick(NPCLeftClickEvent event) {
        if (handleNpcClick(event.getClicker(), event.getNPC())) {
            event.setCancelled(true);
        }
    }
    public void showDialog(Player player, NpcDialog dialog) {
        dialog.show(player);
    }
    NpcDialog configuredDialog(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            if (getConfig() != null && getConfig().isConfigurationSection("dialogs." + name)) {
                return NpcDialog.read(getConfig().getConfigurationSection("dialogs." + name));
            }
        } catch (IllegalArgumentException ex) {
            if (getLogger() != null) getLogger().warning("Invalid dialog '" + name + "': " + ex.getMessage());
            return null;
        }
        try {
            return NpcDialog.preset(name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
    boolean handleNpcClick(Player clicker, NPC npc) {
        if (clicker == null || npc == null || !npc.isSpawned()) return false;
        if (activeFollowOptions != null) {
            for (FollowStageOption<?> option : List.copyOf(activeFollowOptions)) {
                if (option.handleClick(clicker, npc)) return true;
            }
        }
        if (stages != null) {
            for (EscortStage stage : List.copyOf(stages)) {
                if (stage.handleClick(clicker, npc)) return true;
            }
        }
        if (following != null && following.handleClick(clicker, npc)) {
            return true;
        }
        return handleConfiguredNpcDialog(clicker, npc);
    }
    private boolean handleConfiguredNpcDialog(Player clicker, NPC npc) {
        NpcDialog matched = findStandaloneDialog(npc);
        if (matched == null) return false;
        if (!(npc.getEntity() instanceof LivingEntity living) || !living.isValid()
                || !clicker.isOnline() || clicker.isDead()
                || !clicker.getWorld().equals(living.getWorld())
                || clicker.getLocation().distanceSquared(living.getLocation()) > 36
                || !living.hasLineOfSight(clicker)
                || !matched.permits(clicker)) return false;
        String npcName = npc.getName() != null && !npc.getName().isBlank() ? npc.getName() : "NPC " + npc.getId();
        showDialog(clicker, matched.resolve(key -> switch (key) {
            case "player" -> clicker.getName();
            case "npc", "npc_name" -> npcName;
            case "npc_id" -> Integer.toString(npc.getId());
            default -> null;
        }));
        return true;
    }
    private NpcDialog findStandaloneDialog(NPC npc) {
        String name = metadata(npc, "lumifollow-dialog").trim();
        if (!name.isEmpty()) return configuredDialog(name);

        ConfigurationSection dialogs = getConfig().getConfigurationSection("dialogs");
        if (dialogs != null) {
            String npcKey = "npc-" + npc.getId();
            if (dialogs.isConfigurationSection(npcKey)) return configuredDialog(npcKey);
            for (String key : dialogs.getKeys(false)) {
                ConfigurationSection sub = dialogs.getConfigurationSection(key);
                if (sub == null) continue;
                int targetNpcId = sub.getInt("npc-id", -1);
                String roleKey = sub.getString("role-key", DEFAULT_ROLE_KEY);
                String targetRole = sub.getString("npc-role", "").trim();
                if ((targetNpcId >= 0 && npc.getId() == targetNpcId)
                        || (!targetRole.isEmpty() && targetRole.equals(metadata(npc, roleKey)))) {
                    return configuredDialog(key);
                }
            }
        }
        return "buyer".equals(metadata(npc, DEFAULT_ROLE_KEY)) ? NpcDialog.cartelBuyer() : null;
    }
    private static String metadata(NPC npc, String key) {
        var data = npc.data();
        Object value = data == null ? null : data.get(key);
        return value instanceof String text ? text : "";
    }
    boolean openActiveDialog(Player player) {
        if (player == null) return false;
        if (activeFollowOptions != null) {
            for (FollowStageOption<?> option : List.copyOf(activeFollowOptions)) {
                if (option.openDialog(player)) return true;
            }
        }
        if (stages != null) {
            for (EscortStage stage : List.copyOf(stages)) {
                if (stage.openDialog(player)) return true;
            }
        }
        return false;
    }
    void retryConfiguredNpcs() {
        // A single scan covers every missing escort in this server tick.
        int tick = Bukkit.getCurrentTick();
        if (lastNpcRetryTick == tick) return;
        lastNpcRetryTick = tick;
        ensureConfiguredNpcs();
    }
    Location citizensHome(NPC npc) {
        if (npc == null) return null;
        Location recorded = citizensHomes.get(npc.getId());
        if (recorded != null) return recorded.clone();
        Location home = EscortStage.snapshotLocation(npc);
        if (home != null && leases.owner(npc) == null) citizensHomes.put(npc.getId(), home);
        return home;
    }
    void ensureConfiguredNpcs() {
        try {
            if (!CitizensAPI.hasImplementation()) return;
            NPCRegistry registry = CitizensAPI.getNPCRegistry();
            if (registry == null) return;
            ConfigurationSection escorts = getConfig().getConfigurationSection("escorts");
            if (escorts == null) return;
            for (String key : escorts.getKeys(false)) {
                ConfigurationSection sub = escorts.getConfigurationSection(key);
                if (sub == null) continue;
                int npcId, destinationId;
                try {
                    npcId = EscortProfile.readNpcId(sub, "npc-id");
                    if (npcId < 0) continue;
                    destinationId = EscortProfile.readDestinationNpcId(sub);
                } catch (IllegalArgumentException ignored) {
                    // Profile loading reports invalid IDs. Keep provisioning other routes.
                    continue;
                }
                if (npcId == destinationId) continue;
                ensureNpcSpawnedAndRecordHome(registry, npcId);
                ensureNpcSpawnedAndRecordHome(registry, destinationId);
            }
        } catch (Throwable ignored) {}
    }
    private void ensureNpcSpawnedAndRecordHome(NPCRegistry registry, int npcId) {
        if (npcId < 0) return;
        NPC npc = registry.getById(npcId);
        if (npc == null) return;
        if (!npc.isSpawned()) {
            Location stored = npc.getStoredLocation();
            if (stored != null && stored.getWorld() != null) npc.spawn(stored);
        }
        if (!citizensHomes.containsKey(npcId)) citizensHome(npc);
    }
    boolean releaseNpcLease(int npcId) {
        for (NPC npc : List.copyOf(leases.snapshot().keySet())) {
            if (npc.getId() == npcId) {
                leases.forceRelease(npc);
                if (following != null) following.release(npc);
                return true;
            }
        }
        return false;
    }
    int releaseAllLeases() {
        Set<NPC> leased = new HashSet<>(leases.snapshot().keySet());
        leases.clear();
        if (following != null) {
            for (NPC npc : leased) following.release(npc);
        }
        return leased.size();
    }
    String npcBusyMessage() {
        return getConfig().getString("messages.npc-busy", EscortStage.DEFAULT_BUSY_MESSAGE);
    }
    String npcDiedMessage() {
        return getConfig().getString("messages.npc-died", EscortStage.DEFAULT_DIED_MESSAGE);
    }
    String formatStageDescription(EscortProfile profile) {
        String defaultTemplate = profile.hasDestinationNpc()
                ? "Escort {npc} to {destination}"
                : "Escort {npc} to {world} ({x}, {y}, {z})";
        String template = getConfig().getString("messages.stage-description", defaultTemplate);
        if (template == null) return null;
        String npcName = "NPC " + profile.npcId();
        String destNpcName = profile.hasDestinationNpc() ? "NPC " + profile.destinationNpcId() : "";
        Location destLoc = null;
        try {
            if (CitizensAPI.hasImplementation()) {
                NPC npc = CitizensAPI.getNPCRegistry().getById(profile.npcId());
                if (npc != null && npc.getName() != null && !npc.getName().isBlank()) {
                    npcName = npc.getName();
                }
                if (profile.hasDestinationNpc()) {
                    NPC dest = CitizensAPI.getNPCRegistry().getById(profile.destinationNpcId());
                    if (dest != null) {
                        if (dest.getName() != null && !dest.getName().isBlank()) {
                            destNpcName = dest.getName();
                        }
                        destLoc = EscortStage.snapshotLocation(dest);
                    }
                }
            }
        } catch (Throwable ignored) {}
        String world = profile.hasDestinationNpc()
                ? (destLoc != null && destLoc.getWorld() != null ? destLoc.getWorld().getName() : "unknown")
                : profile.world();
        String x = profile.hasDestinationNpc() ? (destLoc != null ? String.valueOf(destLoc.getX()) : "0.0") : String.valueOf(profile.x());
        String y = profile.hasDestinationNpc() ? (destLoc != null ? String.valueOf(destLoc.getY()) : "0.0") : String.valueOf(profile.y());
        String z = profile.hasDestinationNpc() ? (destLoc != null ? String.valueOf(destLoc.getZ()) : "0.0") : String.valueOf(profile.z());
        String destination = profile.hasDestinationNpc()
                ? destNpcName
                : world + " (" + x + ", " + y + ", " + z + ")";
        return template
                .replace("{npc}", npcName)
                .replace("{npc_name}", npcName)
                .replace("{npc_id}", String.valueOf(profile.npcId()))
                .replace("{destination}", destination)
                .replace("{destination_npc}", destNpcName)
                .replace("{destination_npc_name}", destNpcName)
                .replace("{destination_npc_id}", profile.hasDestinationNpc() ? String.valueOf(profile.destinationNpcId()) : "")
                .replace("{world}", world)
                .replace("{x}", x)
                .replace("{y}", y)
                .replace("{z}", z);
    }
    EscortProfile profile(String name) {
        ConfigurationSection section = getConfig().getConfigurationSection("escorts." + name);
        if (section == null) {
            reloadConfig();
            section = getConfig().getConfigurationSection("escorts." + name);
            if (section != null) ensureConfiguredNpcs();
        }
        if (section == null) {
            throw new IllegalArgumentException("Unknown LumiFollow escort profile '" + name
                    + "'. Add it under 'escorts." + name + "' in plugins/LumiFollow/config.yml (available: "
                    + String.join(", ", availableProfiles()) + ")");
        }
        try {
            return EscortProfile.read(section);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid LumiFollow escort profile '" + name + "': " + ex.getMessage(), ex);
        }
    }
    @Override public void onDisable() {
        if (task != null) task.cancel();
        for (EscortStage stage : List.copyOf(stages)) stage.stopAll();
        stages.clear();
        for (FollowStageOption<?> option : List.copyOf(activeFollowOptions)) option.stopAll();
        activeFollowOptions.clear();
        followOptions.clear();
        leases.clear();
        citizensHomes.clear();
        if (following != null) following.close();
    }
}

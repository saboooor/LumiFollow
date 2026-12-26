package io.github.saboooor.lumifollow.quests;

import io.github.saboooor.lumifollow.FollowController;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Player dialog controls and permission-gated escort administration. */
public final class LumiFollowCommand implements CommandExecutor, TabCompleter {
    private final LumiFollowPlugin plugin;

    public LumiFollowCommand(LumiFollowPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("dialog") || sub.equals("close")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("§cOnly players can use NPC dialogs.");
                return true;
            }
            if (sub.equals("close")) {
                player.closeDialog();
            } else if (!plugin.openActiveDialog(player)) {
                player.sendMessage("§7You have no active NPC dialog.");
            }
            return true;
        }
        if (!sender.hasPermission("lumifollow.admin")) {
            sender.sendMessage("§cYou do not have permission to use this command.");
            return true;
        }
        return switch (sub) {
            case "reload" -> handleReload(sender);
            case "status" -> handleStatus(sender);
            case "release" -> handleRelease(sender, args);
            default -> {
                sender.sendMessage("§eUsage: /" + label + " <dialog|close|status|reload|release <npc-id|all>>");
                yield true;
            }
        };
    }

    private boolean handleReload(CommandSender sender) {
        try {
            int count = plugin.reloadPluginConfig();
            sender.sendMessage("§aLumiFollow configuration reloaded (" + count + " escort profile(s) loaded).");
        } catch (IllegalArgumentException ex) {
            sender.sendMessage("§cFailed to reload LumiFollow configuration: " + ex.getMessage());
        }
        return true;
    }

    private boolean handleStatus(CommandSender sender) {
        int activeEscortSessions = plugin.stages.stream().mapToInt(EscortStage::activeSessionCount).sum();
        int activeOptionSessions = plugin.followOptions.stream().mapToInt(FollowStageOption::activeSessionCount).sum();
        Map<NPC, Object> leased = plugin.leases.snapshot();
        Map<NPC, FollowController> controllers = plugin.following != null ? plugin.following.controllers() : Map.of();

        sender.sendMessage("§6--- LumiFollow Status ---");
        sender.sendMessage("§7Escort stages loaded: §f" + plugin.stages.size()
                + " §7(active sessions: §f" + activeEscortSessions + "§7)");
        sender.sendMessage("§7Follow stage options loaded: §f" + plugin.followOptions.size()
                + " §7(active sessions: §f" + activeOptionSessions + "§7)");
        sender.sendMessage("§7Active NPC leases: §f" + leased.size());
        for (NPC npc : leased.keySet().stream().sorted(Comparator.comparingInt(NPC::getId)).toList()) {
            sender.sendMessage(" §8- §eNPC #" + npc.getId() + " (" + npc.getName() + ") §7"
                    + describeMovement(npc, controllers.get(npc)));
        }
        return true;
    }

    private static String describeMovement(NPC npc, FollowController controller) {
        var entity = npc.isSpawned() ? npc.getEntity() : null;
        if (entity == null || !entity.isValid()) return "unavailable";
        Player target = controller != null ? controller.target() : null;
        if (target == null) return "stopped";
        String mode = controller.isWaiting() ? "waiting for" : controller.isLeading() ? "leading" : "following";
        String movement = mode + " §f" + target.getName();
        if (!target.isOnline()) return movement + " §7(offline)";
        var here = entity.getLocation();
        var there = target.getLocation();
        if (!here.getWorld().equals(there.getWorld())) return movement + " §7(different worlds)";
        return movement + String.format(Locale.ROOT, " §7(%.1f blocks)", here.distance(there));
    }

    private boolean handleRelease(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§eUsage: /lumifollow release <npc-id|all>");
            return true;
        }
        if ("all".equalsIgnoreCase(args[1])) {
            int count = plugin.releaseAllLeases();
            sender.sendMessage("§aReleased " + count + " NPC lease(s).");
            return true;
        }
        int npcId;
        try {
            npcId = Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            sender.sendMessage("§cInvalid NPC ID: " + args[1]);
            return true;
        }
        if (plugin.releaseNpcLease(npcId)) {
            sender.sendMessage("§aReleased lease and stopped following for NPC #" + npcId + ".");
        } else {
            sender.sendMessage("§eNPC #" + npcId + " is not currently leased by LumiFollow.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        boolean admin = sender.hasPermission("lumifollow.admin");
        if (args.length == 1) {
            List<String> commands = new ArrayList<>();
            if (sender instanceof Player) commands.addAll(List.of("dialog", "close"));
            if (admin) commands.addAll(List.of("status", "reload", "release"));
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return commands.stream()
                    .filter(opt -> opt.startsWith(prefix))
                    .toList();
        }
        if (admin && args.length == 2 && "release".equalsIgnoreCase(args[0])) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> suggestions = new ArrayList<>();
            suggestions.add("all");
            for (NPC npc : plugin.leases.snapshot().keySet()) {
                suggestions.add(String.valueOf(npc.getId()));
            }
            return suggestions.stream().filter(opt -> opt.startsWith(prefix)).toList();
        }
        return List.of();
    }
}


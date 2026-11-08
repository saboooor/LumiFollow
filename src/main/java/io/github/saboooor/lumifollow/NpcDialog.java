package io.github.saboooor.lumifollow;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.object.ObjectContents;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Configurable NPC click dialog backed by Paper's multi-action dialog API. */
public record NpcDialog(String title, String body, List<Button> actions, Button exit,
                        int columns, boolean canCloseWithEscape, String otherPlayerMessage, String permission) {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z0-9_.-]+)}");

    public static final Button DEFAULT_EXIT = new Button("Close", "/lumifollow close", Icon.CLOSE, "Close this dialog.");

    public enum Icon {
        OWNER("item/name_tag"), TRAVEL("item/ender_pearl"), SAVE("item/feather"), RETRIEVE("item/iron_pickaxe"),
        SHARED("item/emerald"), PRIVATE("item/iron_door"), CLOSE("item/barrier"), INFO("item/paper"),
        DIAMOND("item/diamond"), HOME("item/red_bed"), NATURE("item/oak_sapling"), STAR("item/nether_star"),
        COMPASS("item/compass_16"), MAP("item/map"), SPYGLASS("item/spyglass"),
        ENDER_EYE("item/ender_eye"), ELYTRA("item/elytra"), FIREWORK("item/firework_rocket"),
        IRON("item/iron_ingot"), GOLD("item/gold_ingot"), COPPER("item/copper_ingot"),
        NETHERITE("item/netherite_ingot"), AMETHYST("item/amethyst_shard"), QUARTZ("item/quartz"),
        COAL("item/coal"), REDSTONE("item/redstone"), LAPIS("item/lapis_lazuli"),
        SWORD("item/diamond_sword"), AXE("item/diamond_axe"), BOW("item/bow"),
        TRIDENT("item/trident"), HELMET("item/diamond_helmet"),
        APPLE("item/apple"), GOLDEN_APPLE("item/golden_apple"), BREAD("item/bread"),
        CARROT("item/carrot"), WHEAT("item/wheat"), FISHING_ROD("item/fishing_rod"),
        BUCKET("item/bucket"), WATER_BUCKET("item/water_bucket"), LAVA_BUCKET("item/lava_bucket"),
        BOOK("item/book"), ENCHANTED_BOOK("item/enchanted_book"), BLAZE_ROD("item/blaze_rod"),
        SLIME_BALL("item/slime_ball"), BONE("item/bone"), LEATHER("item/leather"),
        BRICK("item/brick"), HONEY_BOTTLE("item/honey_bottle"), SNOWBALL("item/snowball"),
        SHEARS("item/shears"), TORCH("item/glowstone_dust"), CLOCK("item/clock_00"),
        FURNACE("item/blaze_powder"), BREWING_STAND("item/brewing_stand"),
        CRAFTING_TABLE("item/crafting_table"), SEEDS("item/wheat_seeds"), ARROW("item/arrow");

        private final String sprite;
        Icon(String sprite) { this.sprite = sprite; }
        public String sprite() { return sprite; }

        public static Icon parse(String raw) {
            if (raw == null || raw.isBlank()) return null;
            String normalized = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            for (Icon icon : values()) {
                if (icon.name().equals(normalized) || icon.sprite.equalsIgnoreCase(raw.trim())) {
                    return icon;
                }
            }
            throw new IllegalArgumentException("Unknown dialog icon: " + raw);
        }
    }

    public record Button(String label, String command, Icon icon, String lore, int width, boolean dynamic) {
        public Button {
            if (label == null || label.isBlank()) throw new IllegalArgumentException("Dialog button label must not be blank");
            if (command == null || command.isBlank()) throw new IllegalArgumentException("Dialog button command must not be blank");
            lore = lore == null ? "" : lore;
            if (width <= 0) throw new IllegalArgumentException("Dialog button width must be positive");
        }
        public Button(String label, String command, Icon icon, String lore) {
            this(label, command, icon, lore, 300, false);
        }
        public Button(String label, String command, Icon icon) {
            this(label, command, icon, "", 300, false);
        }
        public Button(String label, String command) {
            this(label, command, Icon.INFO, "", 300, false);
        }

        public Button resolve(UnaryOperator<String> lookup) {
            return new Button(
                    replacePlaceholders(label, lookup),
                    replacePlaceholders(command, lookup),
                    icon,
                    replacePlaceholders(lore, lookup),
                    width,
                    dynamic
            );
        }

        static Button read(Map<?, ?> map) {
            if (map == null) throw new IllegalArgumentException("Dialog button must not be null");
            String label = stringVal(map.get("label"));
            String command = stringVal(map.get("command"));
            Icon icon = map.containsKey("icon") ? Icon.parse(stringVal(map.get("icon"))) : Icon.INFO;
            String lore = map.containsKey("lore") && map.get("lore") != null ? String.valueOf(map.get("lore")) : "";
            int width = map.get("width") instanceof Number n ? n.intValue() : 300;
            boolean dynamic = map.get("dynamic") instanceof Boolean b && b;
            return new Button(label, command, icon, lore, width, dynamic);
        }

        static Button read(ConfigurationSection section) {
            if (section == null) throw new IllegalArgumentException("Dialog button section must not be null");
            String label = section.getString("label");
            String command = section.getString("command");
            Icon icon = section.isSet("icon") ? Icon.parse(section.getString("icon")) : Icon.INFO;
            String lore = section.getString("lore", "");
            int width = section.getInt("width", 300);
            boolean dynamic = section.getBoolean("dynamic", false);
            return new Button(label, command, icon, lore, width, dynamic);
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("label", label);
            map.put("command", command);
            if (icon != null) map.put("icon", icon.name());
            if (!lore.isEmpty()) map.put("lore", lore);
            if (width != 300) map.put("width", width);
            if (dynamic) map.put("dynamic", true);
            return map;
        }

        void write(ConfigurationSection section) {
            section.set("label", label);
            section.set("command", command);
            if (icon != null) section.set("icon", icon.name());
            if (!lore.isEmpty()) section.set("lore", lore);
            if (width != 300) section.set("width", width);
            if (dynamic) section.set("dynamic", true);
        }
    }

    public NpcDialog {
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Dialog title must not be blank");
        body = body == null ? "" : body;
        if (actions == null || actions.isEmpty()) throw new IllegalArgumentException("Dialog requires at least one action button");
        actions = List.copyOf(actions);
        exit = exit == null ? DEFAULT_EXIT : exit;
        if (columns < 1) throw new IllegalArgumentException("Dialog columns must be at least 1");
        if (otherPlayerMessage != null && otherPlayerMessage.isBlank()) otherPlayerMessage = null;
        if (permission != null && permission.isBlank()) permission = null;
    }

    public NpcDialog(String title, String body, List<Button> actions) {
        this(title, body, actions, DEFAULT_EXIT, 1, true, null, null);
    }

    public NpcDialog(String title, String body, List<Button> actions, Button exit) {
        this(title, body, actions, exit, 1, true, null, null);
    }

    public NpcDialog(String title, String body, List<Button> actions, Button exit, int columns, boolean canCloseWithEscape) {
        this(title, body, actions, exit, columns, canCloseWithEscape, null, null);
    }

    /** Built-in cartel enforcer NPC dialog template using the {drug} stage data placeholder. */
    public static NpcDialog cartelEnforcer() {
        return cartelEnforcer("{drug}");
    }

    /** Built-in cartel enforcer NPC dialog for a specific drug or placeholder. */
    public static NpcDialog cartelEnforcer(String drug) {
        if (drug == null || drug.isBlank()) throw new IllegalArgumentException("Cartel enforcer dialog drug must not be blank");
        String message = "Enforcer: I need " + drug + ".\n"
                + "Throw the goods near me to deliver them.\n"
                + "Need help? Choose a guide below.\n"
                + "Your delivery deadline keeps running. Rejecting counts as a refusal.";
        List<Button> actions = List.of(
                new Button("Crafting recipe", "/drugs guide " + drug + " recipe", Icon.CRAFTING_TABLE, "View the crafting recipe for " + drug + "."),
                new Button("How to grow", "/drugs guide " + drug + " growing", Icon.SEEDS, "Learn how to grow the required ingredient."),
                new Button("Learn to make this", "/drugs learn " + drug, Icon.BOOK,
                        "Start a learning quest without a deadline. The enforcer's delivery timer keeps running separately."),
                new Button("Production journal", "/drugs journal", Icon.BOOK, ""),
                new Button("Cut out middleman (3x pay)", "/cartel locate", Icon.SHARED,
                        "Locate the cartel's shaded hideout and deliver the goods directly for 3x the money."),
                new Button("Reject demand", "/cartel reject", Icon.CLOSE,
                        "End this encounter now. Counts as a refusal, with the same consequences as letting time run out.")
        );
        Button exit = new Button("Close", "/drugs guide close", Icon.CLOSE, "Close this guide.");
        return new NpcDialog("Cartel enforcer", message, actions, exit, 1, true,
                "&7The enforcer is here for someone else.", null);
    }

    /** Built-in stationary cartel buyer NPC dialog. */
    public static NpcDialog cartelBuyer() {
        String message = "Throw finished drugs near me to sell. You can also choose a voluntary supply contract with time to grow and produce the goods.";
        List<Button> actions = List.of(
                new Button("Choose supply contract", "/drugs contracts", Icon.SHARED, ""),
                new Button("Production journal", "/drugs journal", Icon.BOOK, "")
        );
        Button exit = new Button("Close", "/drugs guide close", Icon.CLOSE, "Close this dialog.");
        return new NpcDialog("Cartel buyer", message, actions, exit, 1, true, null, "drugs.cartel.sell");
    }

    public static NpcDialog preset(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Dialog preset name must not be blank");
        return switch (name.trim().toLowerCase(Locale.ROOT).replace('_', '-')) {
            case "cartel-enforcer", "cartel", "enforcer" -> cartelEnforcer();
            case "cartel-buyer", "buyer" -> cartelBuyer();
            default -> throw new IllegalArgumentException("Unknown dialog preset: " + name);
        };
    }

    public boolean permits(Player player) {
        return permission == null || (player != null && player.hasPermission(permission));
    }

    public NpcDialog resolve(Map<String, String> placeholders) {
        Objects.requireNonNull(placeholders);
        return resolve(placeholders::get);
    }

    public NpcDialog resolve(UnaryOperator<String> lookup) {
        Objects.requireNonNull(lookup);
        return new NpcDialog(
                replacePlaceholders(title, lookup),
                replacePlaceholders(body, lookup),
                actions.stream().map(button -> button.resolve(lookup)).toList(),
                exit.resolve(lookup),
                columns,
                canCloseWithEscape,
                otherPlayerMessage != null ? replacePlaceholders(otherPlayerMessage, lookup) : null,
                permission
        );
    }

    private static String replacePlaceholders(String input, UnaryOperator<String> lookup) {
        if (input == null || input.isEmpty() || !input.contains("{")) return input;
        Matcher matcher = PLACEHOLDER.matcher(input);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = lookup.apply(key);
            matcher.appendReplacement(out, Matcher.quoteReplacement(value != null ? value : matcher.group(0)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    public static NpcDialog read(ConfigurationSection section) {
        if (section == null) throw new IllegalArgumentException("Dialog configuration section must not be null");
        NpcDialog base = section.isString("preset") ? preset(section.getString("preset")) : null;
        String title = section.getString("title", base != null ? base.title() : null);
        String body;
        if (section.isList("body")) {
            body = String.join("\n", section.getStringList("body"));
        } else {
            body = section.getString("body", base != null ? base.body() : "");
        }
        List<Button> actions = readActions(section, base != null ? base.actions() : null);
        Button exit = section.isConfigurationSection("exit")
                ? Button.read(section.getConfigurationSection("exit"))
                : (base != null ? base.exit() : DEFAULT_EXIT);
        int columns = section.getInt("columns", base != null ? base.columns() : 1);
        boolean canCloseWithEscape = section.getBoolean("can-close-with-escape", base == null || base.canCloseWithEscape());
        String otherPlayerMessage = section.getString("other-player-message", base != null ? base.otherPlayerMessage() : null);
        String permission = section.getString("permission", base != null ? base.permission() : null);
        return new NpcDialog(title, body, actions, exit, columns, canCloseWithEscape, otherPlayerMessage, permission);
    }

    private static List<Button> readActions(ConfigurationSection section, List<Button> fallback) {
        if (section.isList("actions")) {
            List<Map<?, ?>> rawList = section.getMapList("actions");
            List<Button> buttons = new ArrayList<>(rawList.size());
            for (Map<?, ?> map : rawList) {
                buttons.add(Button.read(map));
            }
            return buttons;
        }
        ConfigurationSection actionsSec = section.getConfigurationSection("actions");
        if (actionsSec != null) {
            List<Button> buttons = new ArrayList<>();
            for (String key : actionsSec.getKeys(false)) {
                ConfigurationSection sub = actionsSec.getConfigurationSection(key);
                if (sub != null) buttons.add(Button.read(sub));
            }
            return buttons;
        }
        if (fallback != null) return fallback;
        throw new IllegalArgumentException("Dialog requires an 'actions' list");
    }

    public void write(ConfigurationSection section) {
        section.set("title", title);
        section.set("body", body);
        if (columns != 1) section.set("columns", columns);
        if (!canCloseWithEscape) section.set("can-close-with-escape", false);
        if (otherPlayerMessage != null) section.set("other-player-message", otherPlayerMessage);
        if (permission != null) section.set("permission", permission);
        section.set("actions", actions.stream().map(Button::toMap).toList());
        exit.write(section.createSection("exit"));
    }

    public static Key spriteAtlas() {
        String version = Bukkit.getServer() == null ? "1.21.10" : Bukkit.getMinecraftVersion();
        return spriteAtlas(version);
    }

    public static Key spriteAtlas(String version) {
        String[] parts = version.split("\\.");
        boolean separate = Integer.parseInt(parts[0]) > 1
                || parts.length > 2 && Integer.parseInt(parts[1]) == 21 && Integer.parseInt(parts[2]) >= 11
                || Integer.parseInt(parts[1]) > 21;
        return Key.key(separate ? "minecraft:items" : "minecraft:blocks");
    }

    public static Component buttonLabel(Button value) {
        Component text = Component.text(value.label());
        if (value.icon() == null) return text;
        Component icon = Component.object(ObjectContents.sprite(spriteAtlas(), Key.key("minecraft:" + value.icon().sprite())));
        if (value.label().isEmpty()) return icon;
        return icon.append(Component.text(" ")).append(text);
    }

    public static ActionButton paperButton(Button value) {
        var action = value.dynamic()
                ? DialogAction.commandTemplate(value.command())
                : DialogAction.staticAction(ClickEvent.runCommand(value.command()));
        return ActionButton.create(buttonLabel(value), Component.text(value.lore()), value.width(), action);
    }

    public DialogBase paperBase() {
        return DialogBase.builder(Component.text(title))
                .pause(false)
                .canCloseWithEscape(canCloseWithEscape)
                .body(Collections.singletonList(DialogBody.plainMessage(Component.text(body), 350)))
                .inputs(List.of())
                .build();
    }

    public Dialog paper() {
        return Dialog.create(factory -> factory.empty()
                .base(paperBase())
                .type(DialogType.multiAction(
                        actions.stream().map(NpcDialog::paperButton).toList(),
                        paperButton(exit),
                        columns)));
    }

    public void show(Player player) {
        player.showDialog(paper());
    }

    private static String stringVal(Object obj) {
        return obj == null ? null : String.valueOf(obj);
    }
}

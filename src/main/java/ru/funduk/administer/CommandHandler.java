package ru.funduk.administer;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import ru.funduk.administer.enchant.EnchantGui;
import ru.funduk.administer.enchant.EnchantService;
import ru.funduk.administer.gui.AdminGui;
import ru.funduk.administer.gui.LocateGui;
import ru.funduk.administer.locate.LocateService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Все команды и их результаты выводятся только в консоль.
 * Игрокам в чат не отправляется ни успех, ни ошибка, ни uso.
 */
public final class CommandHandler implements org.bukkit.command.CommandExecutor, TabCompleter {

    private final AdMiniSter plugin;
    private final VanishManager vanish;
    private final FoodManager food;
    private final HealthManager health;
    private final EnchantService enchantService;
    private final EnchantGui gui;
    private final AdminGui adminGui;
    private final LocateGui locateGui;
    private final LocateService locateService;

    public CommandHandler(AdMiniSter plugin, VanishManager vanish, FoodManager food,
                          HealthManager health, EnchantService enchantService, EnchantGui gui,
                          AdminGui adminGui, LocateGui locateGui, LocateService locateService) {
        this.plugin = plugin;
        this.vanish = vanish;
        this.food = food;
        this.health = health;
        this.enchantService = enchantService;
        this.gui = gui;
        this.adminGui = adminGui;
        this.locateGui = locateGui;
        this.locateService = locateService;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        String initiator = ConsoleReporter.senderName(sender);

        if (!hasPermission(sender, name)) {
            ConsoleReporter.error(plugin, "[отказ] У " + initiator + " нет разрешения administer." + name);
            return true;
        }

        switch (name) {
            case "vanish" -> handleVanish(sender, args, initiator);
            case "feed" -> handleFeed(sender, args, initiator);
            case "heal" -> handleHeal(sender, args, initiator);
            case "enchant" -> handleEnchant(sender, args, initiator);
            case "administer" -> handleAdminister(sender, args, initiator);
            case "alocate" -> handleAlocate(sender, args, initiator);
            default -> ConsoleReporter.error(plugin, "[команда] Неизвестная команда: " + name);
        }
        return true;
    }

    private boolean hasPermission(CommandSender sender, String command) {
        // Консоль обладает всеми разрешениями; у игроков права выдаются через
        // права по умолчанию "default: op" (или менеджер прав).
        return sender.hasPermission("administer." + command);
    }

    private void handleVanish(CommandSender sender, String[] args, String initiator) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                ConsoleReporter.error(plugin, "[vanish] Консоль должна указать ник: /vanish <ник>");
                return;
            }
            vanish.toggle(player, initiator);
            return;
        }
        if (args.length != 1) {
            usage("vanish", "/vanish [<ник>]");
            return;
        }
        OfflinePlayer target = resolveOffline(args[0]);
        if (target == null) {
            notFound(args[0]);
            return;
        }
        vanish.toggleOffline(target, initiator);
    }

    private void handleFeed(CommandSender sender, String[] args, String initiator) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                ConsoleReporter.error(plugin, "[feed] Консоль должна указать ник: /feed <ник> [<количество/infinite>]");
                return;
            }
            food.feed(player, 20, false, initiator);
            return;
        }
        if (args.length > 2) {
            usage("feed", "/feed [<ник>] [<количество/infinite>]");
            return;
        }
        Player target = resolve(args[0]);
        if (target == null) {
            notFound(args[0]);
            return;
        }
        if (args.length == 1) {
            food.feed(target, 20, false, initiator);
            return;
        }
        String value = args[1].toLowerCase(Locale.ROOT);
        if (value.equals("infinite") || value.equals("inf") || value.equals("бесконечность") || value.equals("∞")) {
            food.feed(target, 20, true, initiator);
            return;
        }
        try {
            int amount = Integer.parseInt(value);
            food.feed(target, amount, false, initiator);
        } catch (NumberFormatException ex) {
            ConsoleReporter.error(plugin, "[feed] Ожидалось число 0..20 или 'infinite', получено: " + args[1]);
        }
    }

    private void handleHeal(CommandSender sender, String[] args, String initiator) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                ConsoleReporter.error(plugin, "[heal] Консоль должна указать ник: /heal <ник> [<количество>]");
                return;
            }
            health.heal(player, null, initiator);
            return;
        }
        if (args.length > 2) {
            usage("heal", "/heal [<ник>] [<количество>]");
            return;
        }
        Player target = resolve(args[0]);
        if (target == null) {
            notFound(args[0]);
            return;
        }
        if (args.length == 1) {
            health.heal(target, null, initiator);
            return;
        }
        String value = args[1].toLowerCase(Locale.ROOT);
        if (value.equals("max") || value.equals("full") || value.equals("макс")) {
            health.heal(target, null, initiator);
            return;
        }
        try {
            health.heal(target, Double.parseDouble(value), initiator);
        } catch (NumberFormatException ex) {
            ConsoleReporter.error(plugin, "[heal] Ожидалось число (полусердечки), получено: " + args[1]);
        }
    }

    private void handleEnchant(CommandSender sender, String[] args, String initiator) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                ConsoleReporter.error(plugin, "[enchant] Консоль: /enchant <ник> <зачарование> <уровень|0> | /enchant <ник> clear|name|lore ...");
                return;
            }
            gui.open(player, player);
            ConsoleReporter.info(plugin, "[GUI] Игрок " + player.getName() + " открыл GUI зачарования для себя");
            return;
        }
        if (args.length == 1) {
            Player target = resolve(args[0]);
            if (target == null) {
                notFound(args[0]);
                return;
            }
            if (!(sender instanceof Player viewer)) {
                ConsoleReporter.error(plugin, "[enchant] GUI можно открыть только из игры. "
                        + "Из консоли: /enchant " + target.getName() + " <зачарование> <уровень|0>");
                return;
            }
            gui.open(viewer, target);
            ConsoleReporter.info(plugin, "[GUI] Игрок " + viewer.getName()
                    + " открыл GUI зачарования для " + target.getName());
            return;
        }
        if (args.length < 3) {
            usage("enchant", "/enchant [<ник>] | /enchant <ник> <зачарование> <уровень|0> | /enchant <ник> clear|name|lore ...");
            return;
        }

        Player target = resolve(args[0]);
        if (target == null) {
            notFound(args[0]);
            return;
        }
        ItemStack held = target.getInventory().getItemInMainHand();
        if (held == null || held.getType().isAir()) {
            ConsoleReporter.error(plugin, "[enchant] У игрока " + target.getName() + " нет предмета в главной руке");
            return;
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        ItemStack updated;
        switch (sub) {
            case "clear" -> {
                updated = enchantService.clearEnchantments(held);
                ConsoleReporter.success(plugin, "[enchant] Все зачарования сняты с предмета игрока "
                        + target.getName() + " (инициатор: " + initiator + ")");
            }
            case "name" -> {
                String text = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                if (text.equalsIgnoreCase("clear") || text.equalsIgnoreCase("none")) {
                    text = "";
                }
                updated = enchantService.setDisplay(held, text, null);
                ConsoleReporter.success(plugin, "[enchant] Название предмета игрока " + target.getName()
                        + " обновлено (инициатор: " + initiator + ")");
            }
            case "lore" -> {
                String text = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                List<String> lines;
                if (text.equalsIgnoreCase("clear") || text.equalsIgnoreCase("none") || text.isEmpty()) {
                    lines = Collections.emptyList();
                } else {
                    lines = Arrays.stream(text.split("[;|]", -1)).map(String::trim).toList();
                }
                updated = enchantService.setDisplay(held, null, lines);
                ConsoleReporter.success(plugin, "[enchant] Описание предмета игрока " + target.getName()
                        + " обновлено (инициатор: " + initiator + ")");
            }
            default -> {
                String key = EnchantService.normalizeKey(args[1]);
                try {
                    int level = Integer.parseInt(args[2]);
                    if (level < 0 || level > 255) {
                        ConsoleReporter.error(plugin, "[enchant] Уровень должен быть от 0 до 255 (получено: " + args[2] + ")");
                        return;
                    }
                    updated = enchantService.applyEnchantment(held, key, level);
                    if (level == 0) {
                        ConsoleReporter.success(plugin, "[enchant] Зачарование " + key + " снято с предмета игрока "
                                + target.getName() + " (инициатор: " + initiator + ")");
                    } else {
                        ConsoleReporter.success(plugin, "[enchant] Зачарование " + key + " уровня " + level
                                + " применено к предмету игрока " + target.getName()
                                + " (инициатор: " + initiator + ")");
                    }
                } catch (NumberFormatException ex) {
                    ConsoleReporter.error(plugin, "[enchant] Ожидалось число 0..255, получено: " + args[2]);
                    return;
                }
            }
        }
        target.getInventory().setItemInMainHand(updated);
    }

    private void handleAdminister(CommandSender sender, String[] args, String initiator) {
        if (args.length == 0 && sender instanceof Player player) {
            adminGui.open(player);
            ConsoleReporter.info(plugin, "[GUI] Игрок " + player.getName() + " открыл главное меню AdMiniSter");
            return;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            ConsoleReporter.info(plugin, "[status] AdMiniSter v" + plugin.getDescription().getVersion()
                    + " | скрытых: " + vanish.vanishedCount()
                    + " | бесконечный голод: " + food.infiniteCount()
                    + " | зачарований: " + enchantService.getCatalog().size()
                    + " | биомов: " + locateService.getBiomes().size()
                    + " | структур: " + locateService.getStructures().size()
                    + " | NBT: " + (enchantService.getNbt().isAvailable() ? "доступен" : "НЕДОСТУПЕН")
                    + " | PlayerInfoRemove: " + (plugin.getTabHider().isAvailable() ? "доступен" : "не используется"));
            if (!enchantService.getNbt().isAvailable()) {
                ConsoleReporter.warn(plugin, "[status] Причина недоступности NBT: " + enchantService.getNbt().getError());
                ConsoleReporter.info(plugin, "[status] Диагностика NBT: " + enchantService.getNbt().describe());
            }
            return;
        }
        if (args[0].equalsIgnoreCase("reload")) {
            plugin.reload();
            return;
        }
        if (args[0].equalsIgnoreCase("selftest")) {
            runSelfTest();
            return;
        }
        usage("administer", "/administer [reload|status|selftest]");
    }

    private void handleAlocate(CommandSender sender, String[] args, String initiator) {
        if (args.length == 0) {
            if (sender instanceof Player player) {
                locateGui.open(player);
                ConsoleReporter.info(plugin, "[GUI-Locate] Игрок " + player.getName()
                        + " открыл каталог биомов/структур (инициатор: " + initiator + ")");
            } else {
                ConsoleReporter.error(plugin, "[alocate] Консоль: /alocate <biome|structure> <ключ> [ник]");
            }
            return;
        }
        if (args.length < 2 || args.length > 3) {
            ConsoleReporter.error(plugin, "[использование] /alocate [<биом|structure> <ключ> [ник]]");
            return;
        }
        String kind = args[0].toLowerCase(Locale.ROOT);
        if (!kind.equals("biome") && !kind.equals("structure")) {
            ConsoleReporter.error(plugin, "[alocate] Укажите тип: biome или structure");
            return;
        }
        locateService.locateFromConsole(kind, args[1], args.length == 3 ? args[2] : null);
    }

    private void runSelfTest() {
        var nbt = enchantService.getNbt();
        ConsoleReporter.info(plugin, "[selftest] " + nbt.describe());
        if (!nbt.isAvailable()) {
            ConsoleReporter.error(plugin, "[selftest] NBT недоступен: " + nbt.getError());
            return;
        }
        ItemStack probe = new ItemStack(Material.DIAMOND_SWORD);
        ConsoleReporter.info(plugin, "[selftest] старт: " + nbt.describeTag(nbt.toNms(probe)));
        ItemStack enchanted = enchantService.applyEnchantment(probe, "minecraft:sharpness", 255);
        ConsoleReporter.info(plugin, "[selftest] после зачарования: "
                + nbt.describeTag(nbt.toNms(enchanted))
                + " | прочитано: " + enchantService.getEnchantments(enchanted));
        ItemStack named = enchantService.setDisplay(enchanted, "&6Тест", Collections.singletonList("&aЛор"));
        ConsoleReporter.info(plugin, "[selftest] после имени/lore: " + nbt.describeTag(nbt.toNms(named)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!hasPermission(sender, command.getName().toLowerCase(Locale.ROOT))) {
            return Collections.emptyList();
        }
        String name = command.getName().toLowerCase(Locale.ROOT);
        List<String> players = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            players.add(player.getName());
        }
        if (args.length == 1) {
            if (name.equals("administer")) {
                return filter(List.of("reload", "status", "selftest"), args[0]);
            }
            if (name.equals("alocate")) {
                return filter(List.of("biome", "structure"), args[0]);
            }
            return filter(players, args[0]);
        }
        if (args.length == 2) {
            if (name.equals("feed")) {
                List<String> options = new ArrayList<>(players);
                options.addAll(List.of("infinite", "0", "5", "10", "15", "20"));
                return filter(options, args[1]);
            }
            if (name.equals("heal")) {
                List<String> options = new ArrayList<>(players);
                options.add("max");
                return filter(options, args[1]);
            }
            if (name.equals("enchant")) {
                List<String> options = new ArrayList<>(players);
                options.add("clear");
                for (String key : enchantService.getCatalog().keySet()) {
                    options.add(key);
                    if (options.size() >= 60) {
                        break;
                    }
                }
                return filter(options, args[1]);
            }
        }
        if (args.length == 2 && name.equals("alocate")) {
            List<String> keys = args[0].equalsIgnoreCase("biome")
                    ? new ArrayList<>(locateService.getBiomes().keySet())
                    : new ArrayList<>(locateService.getStructures().keySet());
            return filter(keys, args[1]);
        }
        if (args.length == 3 && name.equals("alocate")) {
            return filter(players, args[2]);
        }
        if (args.length == 3 && name.equals("enchant")) {
            return filter(List.of("1", "5", "10", "50", "100", "127", "255", "0"), args[2]);
        }
        return Collections.emptyList();
    }

    private static List<String> filter(List<String> source, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String entry : source) {
            if (entry.toLowerCase(Locale.ROOT).startsWith(lower)) {
                result.add(entry);
            }
        }
        return result;
    }

    private Player resolve(String name) {
        Player exact = Bukkit.getPlayerExact(name);
        return exact != null ? exact : Bukkit.getPlayer(name);
    }

    private OfflinePlayer resolveOffline(String name) {
        Player online = resolve(name);
        if (online != null) {
            return online;
        }
        if (name == null || name.isEmpty() || name.length() > 16) {
            return null;
        }
        try {
            return Bukkit.getOfflinePlayer(name);
        } catch (Throwable ex) {
            return null;
        }
    }

    private void notFound(String name) {
        ConsoleReporter.error(plugin, "[поиск] Игрок не найден (или не в сети): " + name);
    }

    private void usage(String command, String syntax) {
        ConsoleReporter.error(plugin, "[использование] " + syntax + "  (команда: /" + command + ")");
    }
}

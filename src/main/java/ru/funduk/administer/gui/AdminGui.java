package ru.funduk.administer.gui;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import ru.funduk.administer.AdMiniSter;
import ru.funduk.administer.ConsoleReporter;
import ru.funduk.administer.FoodManager;
import ru.funduk.administer.HealthManager;
import ru.funduk.administer.VanishManager;
import ru.funduk.administer.enchant.EnchantGui;
import ru.funduk.administer.enchant.EnchantService;
import ru.funduk.administer.locate.LocateService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Главное GUI со всеми функциями плагина: vanish, feed, heal,
 * зачарование, locate + Xaero, перезагрузка.
 */
public final class AdminGui {

    private static final String TITLE = ChatColor.DARK_RED + "AdMiniSter" + ChatColor.GRAY + " | Панель админа";

    private final AdMiniSter plugin;
    private final VanishManager vanish;
    private final FoodManager food;
    private final HealthManager health;
    private final EnchantGui enchantGui;
    private final LocateGui locateGui;
    private final LocateService locateService;
    private final Runnable reloadAction;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public AdminGui(AdMiniSter plugin, VanishManager vanish, FoodManager food, HealthManager health,
                    EnchantGui enchantGui, LocateGui locateGui, LocateService locateService,
                    Runnable reloadAction) {
        this.plugin = plugin;
        this.vanish = vanish;
        this.food = food;
        this.health = health;
        this.enchantGui = enchantGui;
        this.locateGui = locateGui;
        this.locateService = locateService;
        this.reloadAction = reloadAction;
    }

    public void open(Player viewer) {
        Session session = sessions.computeIfAbsent(viewer.getUniqueId(), k -> new Session(viewer));
        session.screen = Screen.MAIN;
        reopen(session);
    }

    public boolean isOpen(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    public void closeAll() {
        for (Session session : new ArrayList<>(sessions.values())) {
            if (session.viewer.isOnline()) {
                session.viewer.closeInventory();
            }
        }
        sessions.clear();
    }

    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player viewer)) {
            return;
        }
        Session session = sessions.get(viewer.getUniqueId());
        if (session == null || !(event.getInventory().getHolder() instanceof Holder holder)
                || holder.session != session) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        int slot = event.getRawSlot();
        try {
            switch (session.screen) {
                case MAIN -> handleMain(session, slot);
                case VANISH_LIST -> handleVanishList(session, slot);
                case FEED -> handleFeed(session, slot);
                case HEAL -> handleHeal(session, slot);
                case NUMPAD -> handleNumpad(session, slot);
                case NAME -> handleName(session, slot);
                case PLAYER_PICK -> handlePlayerPick(session, slot);
            }
        } catch (Throwable ex) {
            ConsoleReporter.error(plugin, "[GUI] Ошибка обработки клика игрока " + viewer.getName()
                    + ": " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
    }

    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            Session session = sessions.get(player.getUniqueId());
            if (session != null && !session.reopening
                    && (session.currentInventory == null || event.getInventory() == session.currentInventory)) {
                sessions.remove(player.getUniqueId());
            }
        }
    }

    private void handleMain(Session session, int slot) {
        Player viewer = session.viewer;
        switch (slot) {
            case 11 -> {
                vanish.toggle(viewer, viewer.getName());
                viewer.updateInventory();
                reopen(session);
                // Смена GameMode на SPECTATOR на Mohist может закрыть инвентарь
                // уже после переоткрытия — восстанавливаем меню на следующем тике.
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (viewer.isOnline() && sessions.containsKey(viewer.getUniqueId())) {
                        reopen(session);
                    }
                });
            }
            case 13 -> {
                session.screen = Screen.FEED;
                reopen(session);
            }
            case 15 -> {
                session.screen = Screen.HEAL;
                reopen(session);
            }
            case 21 -> {
                sessions.remove(viewer.getUniqueId());
                enchantGui.open(viewer, viewer);
            }
            case 23 -> {
                sessions.remove(viewer.getUniqueId());
                locateGui.open(viewer);
            }
            case 29 -> {
                session.screen = Screen.VANISH_LIST;
                session.page = 0;
                reopen(session);
            }
            case 31 -> {
                reloadAction.run();
                reopen(session);
            }
            case 34 -> viewer.closeInventory();
            default -> {
                // Игнорируем
            }
        }
    }

    private void handleVanishList(Session session, int slot) {
        if (slot == 45) {
            session.screen = Screen.MAIN;
            reopen(session);
            return;
        }
        if (slot == 47) {
            session.screen = Screen.NAME;
            session.nameBuffer.setLength(0);
            session.layout = 0;
            session.upper = false;
            reopen(session);
            return;
        }
        if (slot == 53) {
            if (session.page > 0) {
                session.page--;
            }
            reopen(session);
            return;
        }
        if (slot >= 0 && slot < 45) {
            List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
            players.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            int index = session.page * 45 + slot;
            if (index < players.size()) {
                Player target = players.get(index);
                vanish.toggle(target, session.viewer.getName());
                reopen(session);
            }
        }
    }

    private Player resolveTarget(Session session) {
        if (session.targetName == null) {
            return session.viewer;
        }
        Player target = Bukkit.getPlayerExact(session.targetName);
        if (target == null) {
            ConsoleReporter.error(plugin, "[GUI] Игрок не в сети: " + session.targetName);
            return null;
        }
        return target;
    }

    private void handleFeed(Session session, int slot) {
        Player viewer = session.viewer;
        Player target = resolveTarget(session);
        switch (slot) {
            case 10 -> {
                if (target != null) food.feed(target, 0, false, viewer.getName());
            }
            case 12 -> {
                if (target != null) food.feed(target, 5, false, viewer.getName());
            }
            case 14 -> {
                if (target != null) food.feed(target, 10, false, viewer.getName());
            }
            case 16 -> {
                if (target != null) food.feed(target, 15, false, viewer.getName());
            }
            case 19 -> {
                if (target != null) food.feed(target, 20, false, viewer.getName());
            }
            case 21 -> {
                if (target != null) {
                    food.feed(target, 20, !food.isInfinite(target.getUniqueId()), viewer.getName());
                }
            }
            case 22 -> {
                session.pickReturn = Screen.FEED;
                session.screen = Screen.PLAYER_PICK;
                reopen(session);
                return;
            }
            case 24 -> {
                session.numericMode = NumericMode.FEED;
                session.numberBuffer.setLength(0);
                session.screen = Screen.NUMPAD;
                reopen(session);
                return;
            }
            case 40 -> {
                session.screen = Screen.MAIN;
                reopen(session);
                return;
            }
            default -> {
                return;
            }
        }
        if (target != null) {
            target.updateInventory();
        }
        reopen(session);
    }

    private void handleHeal(Session session, int slot) {
        Player viewer = session.viewer;
        Player target = resolveTarget(session);
        switch (slot) {
            case 10 -> {
                if (target != null) health.heal(target, 5D, viewer.getName());
            }
            case 12 -> {
                if (target != null) health.heal(target, 10D, viewer.getName());
            }
            case 14 -> {
                if (target != null) health.heal(target, 15D, viewer.getName());
            }
            case 16 -> {
                if (target != null) health.heal(target, null, viewer.getName());
            }
            case 21 -> {
                session.numericMode = NumericMode.HEAL;
                session.numberBuffer.setLength(0);
                session.screen = Screen.NUMPAD;
                reopen(session);
                return;
            }
            case 22 -> {
                session.pickReturn = Screen.HEAL;
                session.screen = Screen.PLAYER_PICK;
                reopen(session);
                return;
            }
            case 40 -> {
                session.screen = Screen.MAIN;
                reopen(session);
                return;
            }
            default -> {
                return;
            }
        }
        if (target != null) {
            target.updateInventory();
        }
        reopen(session);
    }

    private void handleNumpad(Session session, int slot) {
        switch (slot) {
            case 10 -> appendDigit(session, '1');
            case 11 -> appendDigit(session, '2');
            case 12 -> appendDigit(session, '3');
            case 19 -> appendDigit(session, '4');
            case 20 -> appendDigit(session, '5');
            case 21 -> appendDigit(session, '6');
            case 28 -> appendDigit(session, '7');
            case 29 -> appendDigit(session, '8');
            case 30 -> appendDigit(session, '9');
            case 37 -> {
                if (session.numberBuffer.length() > 0) {
                    session.numberBuffer.setLength(session.numberBuffer.length() - 1);
                }
                reopen(session);
            }
            case 38 -> appendDigit(session, '0');
            case 39 -> {
                session.numberBuffer.setLength(0);
                reopen(session);
            }
            case 45, 53 -> {
                session.screen = session.numericMode == NumericMode.FEED ? Screen.FEED : Screen.HEAL;
                reopen(session);
            }
            case 49 -> {
                try {
                    double value = Double.parseDouble(session.numberBuffer.toString());
                    Player target = resolveTarget(session);
                    if (target != null) {
                        if (session.numericMode == NumericMode.FEED) {
                            food.feed(target, (int) Math.round(value), false, session.viewer.getName());
                        } else {
                            health.heal(target, value, session.viewer.getName());
                        }
                        target.updateInventory();
                    }
                    session.screen = session.numericMode == NumericMode.FEED ? Screen.FEED : Screen.HEAL;
                    reopen(session);
                } catch (NumberFormatException ex) {
                    ConsoleReporter.error(plugin, "[GUI] Ожидалось число, получено: " + session.numberBuffer);
                }
            }
            default -> {
                // Игнорируем
            }
        }
    }

    private void appendDigit(Session session, char digit) {
        if (session.numberBuffer.length() < 6) {
            session.numberBuffer.append(digit);
        }
        reopen(session);
    }

    private void handleName(Session session, int slot) {
        String ch = session.keyChars.get(slot);
        if (ch != null && session.nameBuffer.length() < 16) {
            session.nameBuffer.append(ch);
            reopen(session);
            return;
        }
        switch (slot) {
            case 45, 53 -> {
                session.screen = session.nameReturn == Screen.PLAYER_PICK
                        ? session.pickReturn : Screen.VANISH_LIST;
                reopen(session);
            }
            case 46 -> {
                if (session.nameBuffer.length() > 0) {
                    session.nameBuffer.setLength(session.nameBuffer.length() - 1);
                }
                reopen(session);
            }
            case 47 -> {
                session.nameBuffer.setLength(0);
                reopen(session);
            }
            case 49 -> {
                session.upper = !session.upper;
                reopen(session);
            }
            case 50 -> {
                session.layout = (session.layout + 1) % 3;
                reopen(session);
            }
            case 52 -> {
                String name = session.nameBuffer.toString().trim();
                if (!name.isEmpty()) {
                    if (session.nameReturn == Screen.PLAYER_PICK) {
                        session.targetName = name;
                        session.screen = session.pickReturn;
                    } else {
                        OfflinePlayer target = Bukkit.getOfflinePlayer(name);
                        vanish.toggleOffline(target, session.viewer.getName());
                        session.screen = Screen.VANISH_LIST;
                    }
                } else {
                    session.screen = session.nameReturn == Screen.PLAYER_PICK
                            ? session.pickReturn : Screen.VANISH_LIST;
                }
                reopen(session);
            }
            default -> {
                // Игнорируем
            }
        }
    }

    private void handlePlayerPick(Session session, int slot) {
        if (slot == 45) {
            session.screen = session.pickReturn;
            reopen(session);
            return;
        }
        if (slot == 47) {
            session.nameReturn = Screen.PLAYER_PICK;
            session.nameBuffer.setLength(0);
            session.screen = Screen.NAME;
            reopen(session);
            return;
        }
        if (slot == 49) {
            session.targetName = null;
            session.screen = session.pickReturn;
            reopen(session);
            return;
        }
        if (slot == 53) {
            if (session.page > 0) {
                session.page--;
            }
            reopen(session);
            return;
        }
        if (slot >= 0 && slot < 45) {
            List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
            players.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            int index = session.page * 45 + slot;
            if (index < players.size()) {
                session.targetName = players.get(index).getName();
                session.screen = session.pickReturn;
                reopen(session);
            }
        }
    }

    private void reopen(Session session) {
        if (!session.viewer.isOnline()) {
            sessions.remove(session.viewer.getUniqueId());
            return;
        }
        session.reopening = true;
        try {
            Inventory inventory = build(session);
            session.currentInventory = inventory;
            session.viewer.openInventory(inventory);
        } finally {
            session.reopening = false;
        }
    }

    private Inventory build(Session session) {
        int size = session.screen == Screen.MAIN ? 45 : 54;
        Inventory inv = Bukkit.createInventory(new Holder(session), size, TITLE);
        for (int i = 0; i < size; i++) {
            inv.setItem(i, button(Material.GRAY_STAINED_GLASS_PANE, " "));
        }
        switch (session.screen) {
            case MAIN -> buildMain(session, inv);
            case VANISH_LIST -> buildVanishList(session, inv);
            case FEED -> buildFeed(session, inv);
            case HEAL -> buildHeal(session, inv);
            case NUMPAD -> buildNumpad(session, inv);
            case NAME -> buildName(session, inv);
            case PLAYER_PICK -> buildPlayerPick(session, inv);
        }
        return inv;
    }

    private void buildMain(Session session, Inventory inv) {
        Player viewer = session.viewer;
        inv.setItem(11, button(Material.ENDER_EYE, "&dVanish: " + (vanish.isVanished(viewer) ? "&aВКЛ" : "&cВЫКЛ"),
                "&7ЛКМ: переключить себе", "&7Список игроков — кнопка ниже"));
        inv.setItem(13, button(Material.COOKED_BEEF, "&eFeed",
                "&7Голод: " + viewer.getFoodLevel() + "/20",
                "&7Бесконечный: " + (food.isInfinite(viewer.getUniqueId()) ? "&aда" : "&cнет")));
        inv.setItem(15, button(Material.GOLDEN_APPLE, "&aHeal",
                "&7Здоровье: " + format(viewer.getHealth()) + "/" + format(viewer.getMaxHealth())));
        inv.setItem(21, button(Material.ENCHANTING_TABLE, "&9Зачарование предметов",
                "&7Любые зачарования, до 255 уровня", "&7Название и lore без курсива"));
        inv.setItem(23, button(Material.COMPASS, "&bLocate + Xaero",
                "&7Биомы и структуры (включая моды)",
                "&7Точек: биомов " + locateService.getBiomes().size()
                        + ", структур " + locateService.getStructures().size()));
        inv.setItem(29, button(Material.PLAYER_HEAD, "&fСписок игроков / Vanish",
                "&7Скрыть или показать любого игрока"));
        inv.setItem(31, button(Material.CLOCK, "&7Перезагрузить конфиг и состояние"));
        inv.setItem(34, button(Material.RED_STAINED_GLASS_PANE, "&cЗакрыть"));
        inv.setItem(40, button(Material.PAPER, "&7Статус",
                "&7Скрытых: " + vanish.vanishedCount(),
                "&7Бесконечный голод: " + food.infiniteCount(),
                "&7Зачарований: " + plugin.getEnchantService().getCatalog().size(),
                "&7Результаты всех действий — только в консоль"));
    }

    private void buildVanishList(Session session, Inventory inv) {
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        players.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        int start = session.page * 45;
        for (int i = 0; i < 45 && start + i < players.size(); i++) {
            Player target = players.get(start + i);
            boolean hidden = vanish.isVanished(target);
            inv.setItem(i, button(Material.PLAYER_HEAD, (hidden ? "&a[СКРЫТ] " : "&7") + target.getName(),
                    "&7ЛКМ: " + (hidden ? "показать" : "скрыть")));
        }
        inv.setItem(45, button(Material.BARRIER, "&cГлавное меню"));
        inv.setItem(47, button(Material.NAME_TAG, "&eVanish оффлайн-игрока",
                "&7Ввод ника на клавиатуре в GUI"));
        inv.setItem(53, button(Material.ARROW, "&aСледующая страница"));
    }

    private void buildFeed(Session session, Inventory inv) {
        Player target = resolveTarget(session);
        inv.setItem(10, button(Material.ROTTEN_FLESH, "&cГолод 0"));
        inv.setItem(12, button(Material.BREAD, "&eГолод 5"));
        inv.setItem(14, button(Material.COOKED_BEEF, "&eГолод 10"));
        inv.setItem(16, button(Material.GOLDEN_CARROT, "&eГолод 15"));
        inv.setItem(19, button(Material.COOKED_CHICKEN, "&aГолод 20"));
        inv.setItem(21, button(Material.DIAMOND, "&bБесконечный голод: "
                + (target != null && food.isInfinite(target.getUniqueId()) ? "&aВКЛ" : "&cВЫКЛ"),
                "&7Убирается установкой числа"));
        inv.setItem(22, button(Material.PLAYER_HEAD, "&fИгрок: " + targetLabel(session),
                "&7ЛКМ: выбрать игрока"));
        inv.setItem(24, button(Material.ANVIL, "&fСвоё число (0-20)", "&7Клавиатура в GUI"));
        inv.setItem(40, button(Material.BARRIER, "&cГлавное меню"));
    }

    private void buildHeal(Session session, Inventory inv) {
        Player target = resolveTarget(session);
        inv.setItem(10, button(Material.APPLE, "&eЗдоровье 5"));
        inv.setItem(12, button(Material.GOLDEN_APPLE, "&eЗдоровье 10"));
        inv.setItem(14, button(Material.GOLDEN_APPLE, "&eЗдоровье 15"));
        inv.setItem(16, button(Material.ENCHANTED_GOLDEN_APPLE, "&aПолное лечение"));
        inv.setItem(21, button(Material.ANVIL, "&fСвоё количество", "&7Полу сердечки, клавиатура в GUI"));
        inv.setItem(22, button(Material.PLAYER_HEAD, "&fИгрок: " + targetLabel(session),
                "&7ЛКМ: выбрать игрока"));
        inv.setItem(40, button(Material.BARRIER, "&cГлавное меню"));
    }

    private String targetLabel(Session session) {
        return session.targetName == null ? "&aсебе" : session.targetName;
    }

    private void buildPlayerPick(Session session, Inventory inv) {
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        players.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        int start = session.page * 45;
        for (int i = 0; i < 45 && start + i < players.size(); i++) {
            Player player = players.get(start + i);
            inv.setItem(i, button(Material.PLAYER_HEAD, "&f" + player.getName(),
                    "&7ЛКМ: выбрать для " + (session.pickReturn == Screen.FEED ? "feed" : "heal")));
        }
        inv.setItem(45, button(Material.BARRIER, "&cНазад"));
        inv.setItem(47, button(Material.NAME_TAG, "&eОффлайн-игрок по нику"));
        inv.setItem(49, button(Material.PLAYER_HEAD, "&aСбросить (себе)"));
        inv.setItem(53, button(Material.ARROW, "&aСледующая страница"));
    }

    private void buildNumpad(Session session, Inventory inv) {
        String value = session.numberBuffer.toString();
        inv.setItem(13, button(Material.PAPER, "&fЧисло: " + (value.isEmpty() ? "&8-" : "&a" + value),
                "&7" + (session.numericMode == NumericMode.FEED ? "Голод 0..20" : "Здоровье (полусердечки)")));
        inv.setItem(10, button(Material.EMERALD, "&f1"));
        inv.setItem(11, button(Material.EMERALD, "&f2"));
        inv.setItem(12, button(Material.EMERALD, "&f3"));
        inv.setItem(19, button(Material.EMERALD, "&f4"));
        inv.setItem(20, button(Material.EMERALD, "&f5"));
        inv.setItem(21, button(Material.EMERALD, "&f6"));
        inv.setItem(28, button(Material.EMERALD, "&f7"));
        inv.setItem(29, button(Material.EMERALD, "&f8"));
        inv.setItem(30, button(Material.EMERALD, "&f9"));
        inv.setItem(37, button(Material.ARROW, "&c⌫"));
        inv.setItem(38, button(Material.EMERALD, "&f0"));
        inv.setItem(39, button(Material.BARRIER, "&cОчистить"));
        inv.setItem(45, button(Material.BARRIER, "&cНазад"));
        inv.setItem(49, button(Material.DIAMOND_BLOCK, "&aПрименить"));
        inv.setItem(53, button(Material.BARRIER, "&cНазад"));
    }

    private void buildName(Session session, Inventory inv) {
        session.keyChars.clear();
        String typed = session.nameBuffer.toString();
        inv.setItem(0, button(Material.BARRIER, "&cНазад"));
        inv.setItem(4, button(Material.NAME_TAG, "&eНик оффлайн-игрока",
                "&f" + (typed.isEmpty() ? "&8(пусто)" : typed)));
        String chars = switch (session.layout) {
            case 0 -> session.upper ? "ABCDEFGHIJKLMNOPQRSTUVWXYZ" : "abcdefghijklmnopqrstuvwxyz";
            case 1 -> session.upper ? "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ" : "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
            default -> "0123456789_.-";
        };
        int slot = 9;
        for (int i = 0; i < chars.length() && slot < 45; i++) {
            char c = chars.charAt(i);
            inv.setItem(slot, button(Material.WHITE_STAINED_GLASS_PANE, "&f" + c));
            session.keyChars.put(slot, String.valueOf(c));
            slot++;
        }
        inv.setItem(45, button(Material.BARRIER, "&cНазад"));
        inv.setItem(46, button(Material.ARROW, "&c⌫"));
        inv.setItem(47, button(Material.BARRIER, "&cОчистить"));
        inv.setItem(49, button(Material.LEVER, "&eРегистр"));
        inv.setItem(50, button(Material.CLOCK, "&bРаскладка: " + session.layout));
        inv.setItem(52, button(Material.EMERALD, "&aПрименить"));
        inv.setItem(53, button(Material.BARRIER, "&cНазад"));
    }

    private static String format(double value) {
        return value == (long) value ? String.valueOf((long) value) : String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static ItemStack button(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(EnchantService.colorize(name));
            if (lore.length > 0) {
                List<String> lines = new ArrayList<>();
                for (String line : lore) {
                    lines.add(EnchantService.colorize(line));
                }
                meta.setLore(lines);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private enum Screen { MAIN, VANISH_LIST, FEED, HEAL, NUMPAD, NAME, PLAYER_PICK }
    private enum NumericMode { FEED, HEAL }

    private static final class Session {
        final Player viewer;
        Screen screen = Screen.MAIN;
        NumericMode numericMode = NumericMode.FEED;
        int page = 0;
        String targetName;
        Screen pickReturn = Screen.FEED;
        Screen nameReturn = Screen.VANISH_LIST;
        int layout = 0;
        boolean upper = false;
        final StringBuilder numberBuffer = new StringBuilder();
        final StringBuilder nameBuffer = new StringBuilder();
        final Map<Integer, String> keyChars = new HashMap<>();
        Inventory currentInventory;
        boolean reopening;

        Session(Player viewer) {
            this.viewer = viewer;
        }
    }

    public static final class Holder implements InventoryHolder {
        final Session session;

        Holder(Session session) {
            this.session = session;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }
}

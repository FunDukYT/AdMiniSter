package ru.funduk.administer.gui;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import ru.funduk.administer.ConsoleReporter;
import ru.funduk.administer.enchant.EnchantService;
import ru.funduk.administer.locate.LocateService;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * GUI поиска биомов и структур (включая модные) на базе встроенной команды /locate,
 * с отправкой найденной точки в Xaero's Minimap / World Map.
 */
public final class LocateGui {

    private static final int PER_PAGE = 36;
    private static final int ENTRIES_START = 9;
    private static final String TITLE = ChatColor.DARK_AQUA + "AdMiniSter" + ChatColor.GRAY + " | Locate";

    private final Plugin plugin;
    private final LocateService locateService;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Consumer<Player> backToMain;

    public LocateGui(Plugin plugin, LocateService locateService, Consumer<Player> backToMain) {
        this.plugin = plugin;
        this.locateService = locateService;
        this.backToMain = backToMain;
    }

    public void open(Player viewer) {
        Session session = sessions.computeIfAbsent(viewer.getUniqueId(), k -> new Session(viewer));
        session.screen = Screen.CATALOG;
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
                case CATALOG -> handleCatalog(session, slot);
                case RESULT -> handleResult(session, slot);
                case SEARCH -> handleSearch(session, slot);
            }
        } catch (Throwable ex) {
            ConsoleReporter.error(plugin, "[GUI-Locate] Ошибка обработки клика игрока " + viewer.getName()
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

    private void handleCatalog(Session session, int slot) {
        switch (slot) {
            case 0, 49 -> {
                session.kind = session.kind == Kind.BIOME ? Kind.STRUCTURE : Kind.BIOME;
                session.page = 0;
                reopen(session);
            }
            case 4 -> {
                session.xaero = !session.xaero;
                reopen(session);
            }
            case 45 -> {
                if (session.page > 0) {
                    session.page--;
                }
                reopen(session);
            }
            case 46, 2 -> {
                session.screen = Screen.SEARCH;
                session.searchBuffer.setLength(0);
                session.layout = Layout.RU;
                session.upper = false;
                reopen(session);
            }
            case 47 -> reopen(session);
            case 48 -> {
                locateService.refreshCatalog();
                reopen(session);
            }
            case 52 -> {
                sessions.remove(session.viewer.getUniqueId());
                backToMain.accept(session.viewer);
            }
            case 53 -> {
                int maxPage = Math.max(0, (filtered(session).size() - 1) / PER_PAGE);
                if (session.page < maxPage) {
                    session.page++;
                }
                reopen(session);
            }
            case 8 -> {
                sessions.remove(session.viewer.getUniqueId());
                backToMain.accept(session.viewer);
            }
            default -> {
                if (slot < ENTRIES_START || slot >= ENTRIES_START + PER_PAGE) {
                    return;
                }
                List<Map.Entry<String, String>> entries = filtered(session);
                int index = session.page * PER_PAGE + (slot - ENTRIES_START);
                if (index >= entries.size()) {
                    return;
                }
                String key = entries.get(index).getKey();
                LocateService.Result result = locateService.locate(session.kind.name().toLowerCase(Locale.ROOT), key);
                session.lastResult = result;
                session.lastKey = key;
                if (result != null && session.xaero) {
                    locateService.sendXaeroWaypoint(session.viewer, entries.get(index).getValue(), result);
                }
                session.screen = Screen.RESULT;
                reopen(session);
            }
        }
    }

    private void handleResult(Session session, int slot) {
        switch (slot) {
            case 20 -> {
                if (session.lastResult != null) {
                    locateService.sendXaeroWaypoint(session.viewer, session.lastKey, session.lastResult);
                }
            }
            case 22 -> {
                session.screen = Screen.CATALOG;
                reopen(session);
            }
            case 24 -> {
                sessions.remove(session.viewer.getUniqueId());
                backToMain.accept(session.viewer);
            }
            default -> {
                // Игнорируем
            }
        }
    }

    private void handleSearch(Session session, int slot) {
        String ch = session.keyChars.get(slot);
        if (ch != null && session.searchBuffer.length() < 40) {
            session.searchBuffer.append(ch);
            reopen(session);
            return;
        }
        switch (slot) {
            case 45, 53 -> {
                session.screen = Screen.CATALOG;
                reopen(session);
            }
            case 46 -> {
                if (session.searchBuffer.length() > 0) {
                    session.searchBuffer.setLength(session.searchBuffer.length() - 1);
                }
                reopen(session);
            }
            case 47 -> {
                session.searchBuffer.setLength(0);
                reopen(session);
            }
            case 48 -> {
                if (session.searchBuffer.length() < 40) {
                    session.searchBuffer.append(' ');
                }
                reopen(session);
            }
            case 49 -> {
                session.upper = !session.upper;
                reopen(session);
            }
            case 50 -> {
                session.layout = Layout.values()[(session.layout.ordinal() + 1) % Layout.values().length];
                reopen(session);
            }
            case 52 -> {
                session.search = session.searchBuffer.toString().toLowerCase(Locale.ROOT);
                session.page = 0;
                session.screen = Screen.CATALOG;
                reopen(session);
            }
            default -> {
                // Игнорируем
            }
        }
    }

    private List<Map.Entry<String, String>> filtered(Session session) {
        Map<String, String> catalog = session.kind == Kind.BIOME
                ? locateService.getBiomes() : locateService.getStructures();
        List<Map.Entry<String, String>> entries = new ArrayList<>(catalog.entrySet());
        if (session.search != null && !session.search.isEmpty()) {
            entries.removeIf(e -> !e.getKey().toLowerCase(Locale.ROOT).contains(session.search)
                    && !e.getValue().toLowerCase(Locale.ROOT).contains(session.search));
        }
        entries.sort(Comparator.comparing(Map.Entry::getKey));
        return entries;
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
        Inventory inv = Bukkit.createInventory(new Holder(session), 54, TITLE);
        fillBorder(inv);
        switch (session.screen) {
            case CATALOG -> buildCatalog(session, inv);
            case RESULT -> buildResult(session, inv);
            case SEARCH -> buildSearch(session, inv);
        }
        return inv;
    }

    private void buildCatalog(Session session, Inventory inv) {
        List<Map.Entry<String, String>> entries = filtered(session);
        int start = session.page * PER_PAGE;
        for (int i = 0; i < PER_PAGE; i++) {
            int index = start + i;
            if (index >= entries.size()) {
                break;
            }
            Map.Entry<String, String> entry = entries.get(index);
            inv.setItem(ENTRIES_START + i, button(Material.MAP, "&a" + entry.getValue(),
                    "&8" + entry.getKey(), "&7ЛКМ: найти" + (session.xaero ? " и отправить в Xaero" : "")));
        }
        int maxPage = Math.max(0, (entries.size() - 1) / PER_PAGE);
        inv.setItem(0, button(session.kind == Kind.BIOME ? Material.GRASS_BLOCK : Material.OBSIDIAN,
                "&6Категория: " + (session.kind == Kind.BIOME ? "&aБиомы" : "&bСтруктуры"),
                "&7ЛКМ: переключить"));
        inv.setItem(2, button(Material.COMPASS, "&eПоиск",
                "&7Фильтр: " + (session.search == null ? "&8нет" : session.search)));
        inv.setItem(4, button(Material.MAP, "&bXaero waypoint: " + (session.xaero ? "&aВКЛ" : "&cВЫКЛ"),
                "&7Автоматически отправлять точку в Xaero"));
        inv.setItem(8, button(Material.BARRIER, "&cГлавное меню"));
        inv.setItem(45, button(Material.ARROW, "&aПредыдущая страница"));
        inv.setItem(46, button(Material.COMPASS, "&eПоиск"));
        inv.setItem(47, button(Material.PAPER, "&fСтраница " + (session.page + 1) + " / " + (maxPage + 1)
                + " (&7всего: " + entries.size() + ")"));
        inv.setItem(48, button(Material.CLOCK, "&fОбновить каталог"));
        inv.setItem(49, button(session.kind == Kind.BIOME ? Material.OBSIDIAN : Material.GRASS_BLOCK,
                "&6Сменить категорию"));
        inv.setItem(52, button(Material.BARRIER, "&cГлавное меню"));
        inv.setItem(53, button(Material.ARROW, "&aСледующая страница"));
    }

    private void buildResult(Session session, Inventory inv) {
        LocateService.Result result = session.lastResult;
        if (result == null) {
            inv.setItem(13, button(Material.BARRIER, "&cНе найдено",
                    "&7" + (session.kind == Kind.BIOME ? "Биом" : "Структура") + ": " + session.lastKey,
                    "&7Попробуйте другой ключ или категорию"));
        } else {
            inv.setItem(13, button(Material.COMPASS, "&aНайдено: " + session.lastKey,
                    "&7Координаты: &f" + result.x() + ", " + result.y() + ", " + result.z(),
                    "&7Исходный ответ: " + trim(result.rawMessage())));
            inv.setItem(20, button(Material.MAP, "&bОтправить точку в Xaero",
                    "&7Кликнёт в чате «Add waypoint» в Xaero"));
        }
        inv.setItem(22, button(Material.ARROW, "&aК списку"));
        inv.setItem(24, button(Material.BARRIER, "&cГлавное меню"));
    }

    private void buildSearch(Session session, Inventory inv) {
        session.keyChars.clear();
        String typed = session.searchBuffer.toString();
        inv.setItem(0, button(Material.BARRIER, "&cНазад"));
        inv.setItem(4, button(Material.NAME_TAG, "&eПоиск по названию или ключу",
                "&f" + (typed.isEmpty() ? "&8(пусто)" : typed)));
        String chars = switch (session.layout) {
            case RU -> session.upper
                    ? "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ"
                    : "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
            case EN -> session.upper
                    ? "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
                    : "abcdefghijklmnopqrstuvwxyz";
            case SYM -> "0123456789_.:- ";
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
        inv.setItem(48, button(Material.PAPER, "&fПробел"));
        inv.setItem(49, button(Material.LEVER, "&eРегистр"));
        inv.setItem(50, button(Material.CLOCK, "&bРаскладка: " + session.layout));
        inv.setItem(52, button(Material.EMERALD, "&aПрименить"));
        inv.setItem(53, button(Material.BARRIER, "&cНазад"));
    }

    private static String trim(String text) {
        String clean = text.replace("&", "");
        return clean.length() > 80 ? clean.substring(0, 77) + "..." : clean;
    }

    private static void fillBorder(Inventory inv) {
        ItemStack pane = button(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 54; i++) {
            if (inv.getItem(i) == null) {
                inv.setItem(i, pane);
            }
        }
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

    private enum Screen { CATALOG, RESULT, SEARCH }
    private enum Kind { BIOME, STRUCTURE }
    private enum Layout { RU, EN, SYM }

    private static final class Session {
        final Player viewer;
        Screen screen = Screen.CATALOG;
        Kind kind = Kind.BIOME;
        int page = 0;
        String search;
        boolean xaero = true;
        LocateService.Result lastResult;
        String lastKey = "";
        final StringBuilder searchBuffer = new StringBuilder();
        Layout layout = Layout.RU;
        boolean upper = false;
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

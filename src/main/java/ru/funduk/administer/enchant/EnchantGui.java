package ru.funduk.administer.enchant;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.conversations.ConversationContext;
import org.bukkit.conversations.ConversationFactory;
import org.bukkit.conversations.Prompt;
import org.bukkit.conversations.StringPrompt;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import ru.funduk.administer.ConsoleReporter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * GUI зачарования любого предмета из главной руки.
 * Поддерживает все зачарования сервера (включая модные), конфликтующие зачарования,
 * уровни 1..255, название и описание (lore) предмета.
 */
public final class EnchantGui {

    private static final int PER_PAGE = 45;
    private static final String TITLE = ChatColor.DARK_PURPLE + "AdMiniSter" + ChatColor.GRAY + " | Зачарование";

    private final Plugin plugin;
    private final EnchantService service;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public EnchantGui(Plugin plugin, EnchantService service) {
        this.plugin = plugin;
        this.service = service;
    }

    public void open(Player viewer, Player target) {
        Session session = sessions.computeIfAbsent(viewer.getUniqueId(), k -> new Session(viewer, target));
        session.target = target;
        Inventory inventory = build(session);
        viewer.openInventory(inventory);
    }

    public boolean isGuiOpen(Player player) {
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
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player viewer = (Player) event.getWhoClicked();
        Session session = sessions.get(viewer.getUniqueId());
        if (session == null || !(event.getInventory().getHolder() instanceof Holder)
                || ((Holder) event.getInventory().getHolder()).session != session) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        if (!session.target.isOnline()) {
            return;
        }
        int slot = event.getRawSlot();
        ClickType click = event.getClick();

        switch (session.screen) {
            case MAIN -> handleMain(session, slot);
            case PICKER -> handlePicker(session, slot, click);
            case CURRENT -> handleCurrent(session, slot, click);
        }
    }

    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            Session session = sessions.get(player.getUniqueId());
            if (session != null && !session.reopening) {
                sessions.remove(player.getUniqueId());
            }
        }
    }

    private void handleMain(Session session, int slot) {
        switch (slot) {
            case 10 -> {
                session.screen = Screen.PICKER;
                session.page = 0;
                reopen(session);
            }
            case 12 -> {
                session.screen = Screen.CURRENT;
                session.page = 0;
                reopen(session);
            }
            case 14 -> prompt(session,
                    ChatColor.YELLOW + "Введите название предмета (& для цветов, пусто — сбросить, cancel — отмена):",
                    input -> applyDisplay(session, input, null));
            case 16 -> prompt(session,
                    ChatColor.YELLOW + "Введите описание (строки через ;, пусто — сбросить, cancel — отмена):",
                    input -> {
                        List<String> lines;
                        if (input.isEmpty()) {
                            lines = Collections.emptyList();
                        } else {
                            lines = new ArrayList<>();
                            for (String part : input.split(";", -1)) {
                                lines.add(part.trim());
                            }
                        }
                        applyDisplay(session, null, lines);
                    });
            case 30 -> {
                ItemStack item = session.target.getInventory().getItemInMainHand();
                if (isEditable(item)) {
                    ItemStack updated = service.clearEnchantments(item);
                    session.target.getInventory().setItemInMainHand(updated);
                    ConsoleReporter.success(plugin, "[GUI] Сняты все зачарования с предмета игрока "
                            + session.target.getName() + " (админ: " + session.viewer.getName() + ")");
                    reopen(session);
                }
            }
            case 32 -> {
                service.refreshCatalog();
                reopen(session);
            }
            case 34 -> session.viewer.closeInventory();
            default -> {
                // Клик по остальным слотам игнорируется
            }
        }
    }

    private void handlePicker(Session session, int slot, ClickType click) {
        switch (slot) {
            case 45 -> {
                if (session.page > 0) {
                    session.page--;
                    reopen(session);
                }
            }
            case 46 -> prompt(session,
                    ChatColor.YELLOW + "Поиск по названию или ключу (пусто — сбросить, cancel — отмена):",
                    input -> {
                        session.search = input.isEmpty() ? null : input.toLowerCase(Locale.ROOT);
                        session.page = 0;
                        reopen(session);
                    });
            case 47 -> {
                session.screen = Screen.CURRENT;
                session.page = 0;
                reopen(session);
            }
            case 48 -> prompt(session,
                    ChatColor.YELLOW + "Введите название предмета (& для цветов, пусто — сбросить, cancel — отмена):",
                    input -> applyDisplay(session, input, null));
            case 50 -> prompt(session,
                    ChatColor.YELLOW + "Введите описание (строки через ;, пусто — сбросить, cancel — отмена):",
                    input -> {
                        List<String> lines = input.isEmpty()
                                ? Collections.emptyList()
                                : java.util.Arrays.stream(input.split(";", -1)).map(String::trim).toList();
                        applyDisplay(session, null, lines);
                    });
            case 51 -> {
                service.refreshCatalog();
                reopen(session);
            }
            case 52 -> {
                session.screen = Screen.MAIN;
                reopen(session);
            }
            case 53 -> {
                List<Map.Entry<String, String>> entries = filteredCatalog(session);
                int maxPage = Math.max(0, (entries.size() - 1) / PER_PAGE);
                if (session.page < maxPage) {
                    session.page++;
                    reopen(session);
                }
            }
            default -> {
                if (slot >= 0 && slot < PER_PAGE) {
                    int index = session.page * PER_PAGE + slot;
                    List<Map.Entry<String, String>> entries = filteredCatalog(session);
                    if (index >= entries.size()) {
                        return;
                    }
                    String key = entries.get(index).getKey();
                    if (click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT) {
                        int level = click == ClickType.SHIFT_RIGHT ? 255 : 1;
                        applyEnchant(session, key, level);
                    } else {
                        prompt(session,
                                ChatColor.YELLOW + "Уровень для " + key + " (1-255, 0 — удалить, cancel — отмена):",
                                input -> {
                                    if (input.equalsIgnoreCase("remove") || input.equals("0")) {
                                        applyEnchant(session, key, 0);
                                        return;
                                    }
                                    try {
                                        int level = Integer.parseInt(input);
                                        if (level < 0 || level > 255) {
                                            ConsoleReporter.error(plugin, "[GUI] Уровень должен быть от 0 до 255 (получено: " + input + ")");
                                            return;
                                        }
                                        applyEnchant(session, key, level);
                                    } catch (NumberFormatException ex) {
                                        ConsoleReporter.error(plugin, "[GUI] Ожидалось число от 0 до 255, получено: " + input);
                                    }
                                });
                    }
                }
            }
        }
    }

    private void handleCurrent(Session session, int slot, ClickType click) {
        if (slot == 52) {
            session.screen = Screen.MAIN;
            reopen(session);
            return;
        }
        if (slot == 45) {
            session.screen = Screen.PICKER;
            session.page = 0;
            reopen(session);
            return;
        }
        if (slot == 51) {
            reopen(session);
            return;
        }
        if (slot < 0 || slot >= PER_PAGE) {
            return;
        }
        Map<String, Integer> enchants = service.getEnchantments(session.target.getInventory().getItemInMainHand());
        List<String> keys = new ArrayList<>(enchants.keySet());
        int index = session.page * PER_PAGE + slot;
        if (index >= keys.size()) {
            return;
        }
        String key = keys.get(index);
        if (click == ClickType.RIGHT) {
            applyEnchant(session, key, 0);
        } else {
            prompt(session,
                    ChatColor.YELLOW + "Новый уровень для " + key + " (1-255, 0 — удалить, cancel — отмена):",
                    input -> {
                        if (input.equalsIgnoreCase("remove") || input.equals("0")) {
                            applyEnchant(session, key, 0);
                            return;
                        }
                        try {
                            int level = Integer.parseInt(input);
                            if (level < 0 || level > 255) {
                                ConsoleReporter.error(plugin, "[GUI] Уровень должен быть от 0 до 255 (получено: " + input + ")");
                                return;
                            }
                            applyEnchant(session, key, level);
                        } catch (NumberFormatException ex) {
                            ConsoleReporter.error(plugin, "[GUI] Ожидалось число от 0 до 255, получено: " + input);
                        }
                    });
        }
    }

    private void applyEnchant(Session session, String key, int level) {
        ItemStack item = session.target.getInventory().getItemInMainHand();
        if (!isEditable(item)) {
            ConsoleReporter.error(plugin, "[GUI] У игрока " + session.target.getName() + " нет предмета в главной руке");
            return;
        }
        ItemStack updated = service.applyEnchantment(item, key, level);
        session.target.getInventory().setItemInMainHand(updated);
        if (level <= 0) {
            ConsoleReporter.success(plugin, "[GUI] Зачарование " + key + " снято с предмета игрока "
                    + session.target.getName() + " (админ: " + session.viewer.getName() + ")");
        } else {
            ConsoleReporter.success(plugin, "[GUI] Зачарование " + key + " уровня " + level
                    + " применено к предмету игрока " + session.target.getName()
                    + " (админ: " + session.viewer.getName() + ")");
        }
        reopen(session);
    }

    private void applyDisplay(Session session, String nameOrNull, List<String> loreOrNull) {
        ItemStack item = session.target.getInventory().getItemInMainHand();
        if (!isEditable(item)) {
            ConsoleReporter.error(plugin, "[GUI] У игрока " + session.target.getName() + " нет предмета в главной руке");
            return;
        }
        ItemStack updated = service.setDisplay(item, nameOrNull, loreOrNull);
        session.target.getInventory().setItemInMainHand(updated);
        ConsoleReporter.success(plugin, "[GUI] Обновлено название/описание предмета игрока "
                + session.target.getName() + " (админ: " + session.viewer.getName() + ")");
        reopen(session);
    }

    private void reopen(Session session) {
        if (!session.viewer.isOnline()) {
            sessions.remove(session.viewer.getUniqueId());
            return;
        }
        // Игнорируем событие закрытия при замене инвентаря
        session.reopening = true;
        try {
            session.viewer.openInventory(build(session));
        } finally {
            session.reopening = false;
        }
    }

    private Inventory build(Session session) {
        boolean nbt = service.getNbt().isAvailable();
        ItemStack held = session.target.getInventory().getItemInMainHand();
        Map<String, Integer> current = service.getEnchantments(held);

        Inventory inventory = Bukkit.createInventory(new Holder(session),
                session.screen == Screen.MAIN ? 45 : 54, TITLE);
        if (session.screen == Screen.MAIN) {
            fillBorder(inventory, 45);
            inventory.setItem(22, held.clone());
            inventory.setItem(10, button(Material.ENCHANTED_BOOK, "&dДобавить / изменить зачарование",
                    "&7Все зачарования сервера, включая модные", "&7до 255 уровня, конфликты разрешены"));
            inventory.setItem(12, button(Material.BOOKSHELF, "&aТекущие зачарования",
                    "&7На предмете: " + current.size(), "&7ЛКМ — изменить уровень, ПКМ — удалить"));
            inventory.setItem(14, button(Material.NAME_TAG, "&eНазвание предмета",
                    "&7Поддерживает цвета &c& здесь"));
            inventory.setItem(16, button(Material.WRITTEN_BOOK, "&bОписание (Lore)",
                    "&7Строки разделяются ;"));
            inventory.setItem(30, button(Material.BARRIER, "&cСнять все зачарования"));
            inventory.setItem(32, button(Material.CLOCK, "&fОбновить каталог зачарований"));
            inventory.setItem(34, button(Material.RED_STAINED_GLASS_PANE, "&cЗакрыть"));
            inventory.setItem(40, button(Material.PAPER, "&7Информация",
                    "&7Цель: " + session.target.getName(),
                    "&7NBT-доступ: " + (nbt ? "&aда" : "&cнет (Bukkit fallback)"),
                    "&7Зачарований в каталоге: " + service.getCatalog().size(),
                    "&7Результаты операций идут в консоль"));
            return inventory;
        }

        fillBorder(inventory, 54);
        if (session.screen == Screen.PICKER) {
            List<Map.Entry<String, String>> entries = filteredCatalog(session);
            int start = session.page * PER_PAGE;
            for (int i = 0; i < PER_PAGE; i++) {
                int index = start + i;
                if (index >= entries.size()) {
                    break;
                }
                Map.Entry<String, String> entry = entries.get(index);
                String key = entry.getKey();
                Integer level = current.get(key);
                List<String> lore = new ArrayList<>();
                lore.add("&8" + key);
                if (level != null) {
                    lore.add("&aТекущий уровень: " + level);
                }
                lore.add("&7ЛКМ: ввести уровень (1-255, 0=удалить)");
                lore.add("&7ПКМ: уровень 1 | Shift+ПКМ: уровень 255");
                inventory.setItem(i, button(Material.ENCHANTED_BOOK, "&d" + entry.getValue(), lore));
            }
            int maxPage = Math.max(0, (entries.size() - 1) / PER_PAGE);
            inventory.setItem(45, button(Material.ARROW, "&aПредыдущая страница"));
            inventory.setItem(46, button(Material.COMPASS, "&eПоиск",
                    "&7Фильтр: " + (session.search == null ? "&8нет" : session.search)));
            inventory.setItem(47, button(Material.BOOKSHELF, "&aТекущие зачарования (" + current.size() + ")"));
            inventory.setItem(48, button(Material.NAME_TAG, "&eНазвание"));
            inventory.setItem(49, button(Material.PAPER, "&fСтраница " + (session.page + 1) + " / " + (maxPage + 1)));
            inventory.setItem(50, button(Material.WRITTEN_BOOK, "&bОписание (Lore)"));
            inventory.setItem(51, button(Material.CLOCK, "&fОбновить каталог"));
            inventory.setItem(52, button(Material.BARRIER, "&cГлавное меню"));
            inventory.setItem(53, button(Material.ARROW, "&aСледующая страница"));
        } else {
            List<String> keys = new ArrayList<>(current.keySet());
            int start = session.page * PER_PAGE;
            for (int i = 0; i < PER_PAGE; i++) {
                int index = start + i;
                if (index >= keys.size()) {
                    break;
                }
                String key = keys.get(index);
                inventory.setItem(i, button(Material.ENCHANTED_BOOK,
                        "&d" + service.displayName(key) + " &8" + current.get(key),
                        "&8" + key,
                        "&7ЛКМ: изменить уровень (1-255)",
                        "&7ПКМ: удалить зачарование"));
            }
            inventory.setItem(45, button(Material.ARROW, "&aВсе зачарования"));
            inventory.setItem(51, button(Material.CLOCK, "&fОбновить"));
            inventory.setItem(52, button(Material.BARRIER, "&cГлавное меню"));
        }
        return inventory;
    }

    private List<Map.Entry<String, String>> filteredCatalog(Session session) {
        List<Map.Entry<String, String>> result = new ArrayList<>(service.getCatalog().entrySet());
        if (session.search != null && !session.search.isEmpty()) {
            result.removeIf(entry -> !entry.getKey().toLowerCase(Locale.ROOT).contains(session.search)
                    && !entry.getValue().toLowerCase(Locale.ROOT).contains(session.search));
        }
        result.sort(Comparator.comparing(Map.Entry::getKey));
        return result;
    }

    private void prompt(Session session, String text, Consumer<String> handler) {
        try {
            new ConversationFactory(plugin)
                    .withPrefix(context -> "")
                    .withLocalEcho(false)
                    .withTimeout(60)
                    .withEscapeSequence("cancel")
                    .thatExcludesNonPlayersWithMessage("")
                    .withFirstPrompt(new StringPrompt() {
                        @Override
                        public String getPromptText(ConversationContext context) {
                            return text;
                        }

                        @Override
                        public Prompt acceptInput(ConversationContext context, String input) {
                            if (input != null) {
                                handler.accept(input.trim());
                            }
                            return Prompt.END_OF_CONVERSATION;
                        }
                    })
                    .buildConversation(session.viewer)
                    .begin();
        } catch (IllegalStateException ex) {
            ConsoleReporter.error(plugin, "[GUI] Не удалось запросить ввод у игрока "
                    + session.viewer.getName() + ": " + ex.getMessage());
        }
    }

    private static void fillBorder(Inventory inventory, int size) {
        ItemStack pane = button(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < size; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, pane);
            }
        }
    }

    private static boolean isEditable(ItemStack item) {
        return item != null && !item.getType().isAir();
    }

    private static ItemStack button(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(EnchantService.colorize(name));
            if (lore.length > 0) {
                List<String> lines = new ArrayList<>(lore.length);
                for (String line : lore) {
                    lines.add(EnchantService.colorize(line));
                }
                meta.setLore(lines);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack button(Material material, String name, List<String> lore) {
        return button(material, name, lore.toArray(new String[0]));
    }

    private enum Screen { MAIN, PICKER, CURRENT }

    private static final class Session {
        final Player viewer;
        Player target;
        Screen screen = Screen.MAIN;
        int page = 0;
        String search;
        boolean reopening;

        Session(Player viewer, Player target) {
            this.viewer = viewer;
            this.target = target;
        }
    }

    private static final class Holder implements InventoryHolder {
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

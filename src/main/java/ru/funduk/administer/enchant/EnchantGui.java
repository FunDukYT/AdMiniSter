package ru.funduk.administer.enchant;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * GUI зачарования любого предмета из главной руки целиком внутри инвентаря
 * (без ввода через чат): выбор уровня кнопками или цифровой клавиатурой,
 * ввод названия и lore на виртуальной клавиатуре с раскладками EN/RU/СИМВОЛЫ/ЦВЕТА.
 */
public final class EnchantGui {

    private static final int PER_PAGE = 45;
    private static final String TITLE = ChatColor.DARK_PURPLE + "AdMiniSter" + ChatColor.GRAY + " | Зачарование";

    private static final int[] QUICK_LEVELS = {
            1, 2, 3, 4, 5, 10, 15, 20, 25, 30, 40, 50, 64, 100, 127, 200, 255
    };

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
        session.screen = Screen.MAIN;
        reopen(session);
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
        if (!(event.getWhoClicked() instanceof Player viewer)) {
            return;
        }
        Session session = sessions.get(viewer.getUniqueId());
        if (session == null || !(event.getInventory().getHolder() instanceof Holder holder)
                || holder.session != session) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory() || !session.target.isOnline()) {
            return;
        }
        int slot = event.getRawSlot();
        try {
            switch (session.screen) {
                case MAIN -> handleMain(session, slot);
                case PICKER -> handlePicker(session, slot, event.getClick());
                case CURRENT -> handleCurrent(session, slot, event.getClick());
                case LEVEL -> handleLevel(session, slot);
                case KEYPAD -> handleKeypad(session, slot);
                case TEXT -> handleText(session, slot);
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

    // === MAIN ===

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
            case 14 -> startText(session, TextMode.NAME, Screen.MAIN);
            case 16 -> startText(session, TextMode.LORE, Screen.MAIN);
            case 30 -> {
                ItemStack item = session.target.getInventory().getItemInMainHand();
                if (isEditable(item)) {
                    session.target.getInventory().setItemInMainHand(service.clearEnchantments(item));
                    session.target.updateInventory();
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
                // Игнорируем
            }
        }
    }

    // === PICKER ===

    private void handlePicker(Session session, int slot, ClickType click) {
        switch (slot) {
            case 45 -> {
                if (session.page > 0) {
                    session.page--;
                }
                reopen(session);
            }
            case 46 -> startText(session, TextMode.SEARCH, Screen.PICKER);
            case 47 -> {
                session.screen = Screen.CURRENT;
                session.page = 0;
                reopen(session);
            }
            case 48 -> startText(session, TextMode.NAME, Screen.PICKER);
            case 50 -> startText(session, TextMode.LORE, Screen.PICKER);
            case 51 -> {
                service.refreshCatalog();
                reopen(session);
            }
            case 52 -> {
                session.screen = Screen.MAIN;
                reopen(session);
            }
            case 53 -> {
                int maxPage = Math.max(0, (filteredCatalog(session).size() - 1) / PER_PAGE);
                if (session.page < maxPage) {
                    session.page++;
                }
                reopen(session);
            }
            default -> {
                if (slot < 0 || slot >= PER_PAGE) {
                    return;
                }
                List<Map.Entry<String, String>> entries = filteredCatalog(session);
                int index = session.page * PER_PAGE + slot;
                if (index >= entries.size()) {
                    return;
                }
                String key = entries.get(index).getKey();
                if (click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT) {
                    applyEnchant(session, key, click == ClickType.SHIFT_RIGHT ? 255 : 1, Screen.PICKER);
                } else {
                    openLevelScreen(session, key, Screen.PICKER);
                }
            }
        }
    }

    // === CURRENT ===

    private void handleCurrent(Session session, int slot, ClickType click) {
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
        if (slot == 52) {
            session.screen = Screen.MAIN;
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
            applyEnchant(session, key, 0, Screen.CURRENT);
        } else {
            openLevelScreen(session, key, Screen.CURRENT);
        }
    }

    // === LEVEL ===

    private void openLevelScreen(Session session, String key, Screen returnScreen) {
        session.selectedEnchant = key;
        session.returnScreen = returnScreen;
        session.screen = Screen.LEVEL;
        session.keypadBuffer.setLength(0);
        reopen(session);
    }

    private void handleLevel(Session session, int slot) {
        if (slot < 45) {
            Map<Integer, Integer> quick = quickLevelSlots();
            if (quick.containsKey(slot)) {
                applyEnchant(session, session.selectedEnchant, quick.get(slot), session.returnScreen);
                return;
            }
        }
        switch (slot) {
            case 45, 53 -> {
                session.screen = session.returnScreen;
                reopen(session);
            }
            case 47 -> {
                int max = vanillaMaxLevel(session.selectedEnchant);
                applyEnchant(session, session.selectedEnchant, max, session.returnScreen);
            }
            case 49 -> {
                session.screen = Screen.KEYPAD;
                session.keypadBuffer.setLength(0);
                reopen(session);
            }
            case 51 -> applyEnchant(session, session.selectedEnchant, 0, session.returnScreen);
            default -> {
                // Игнорируем
            }
        }
    }

    private static Map<Integer, Integer> quickLevelSlots() {
        Map<Integer, Integer> map = new HashMap<>();
        for (int i = 0; i < QUICK_LEVELS.length; i++) {
            map.put(9 + i, QUICK_LEVELS[i]);
        }
        return map;
    }

    private static int vanillaMaxLevel(String key) {
        try {
            NamespacedKey namespacedKey = NamespacedKey.fromString(key);
            if (namespacedKey != null) {
                Enchantment enchantment = Enchantment.getByKey(namespacedKey);
                if (enchantment != null) {
                    return Math.max(1, Math.min(255, enchantment.getMaxLevel()));
                }
            }
        } catch (Throwable ignored) {
            // Для модных зачарований нет Bukkit-обёртки
        }
        return 5;
    }

    // === KEYPAD (ввод уровня 1..255 внутри GUI) ===

    private void handleKeypad(Session session, int slot) {
        switch (slot) {
            case 45, 53 -> {
                session.screen = Screen.LEVEL;
                reopen(session);
            }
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
                if (session.keypadBuffer.length() > 0) {
                    session.keypadBuffer.setLength(session.keypadBuffer.length() - 1);
                }
                reopen(session);
            }
            case 38 -> appendDigit(session, '0');
            case 39 -> {
                session.keypadBuffer.setLength(0);
                reopen(session);
            }
            case 49 -> {
                String value = session.keypadBuffer.toString();
                try {
                    int level = Integer.parseInt(value);
                    if (level < 1 || level > 255) {
                        ConsoleReporter.error(plugin, "[GUI] Уровень должен быть от 1 до 255 (введено: " + value + ")");
                        return;
                    }
                    applyEnchant(session, session.selectedEnchant, level, session.returnScreen);
                } catch (NumberFormatException ex) {
                    ConsoleReporter.error(plugin, "[GUI] Ожидалось число от 1 до 255 (введено: " + value + ")");
                }
            }
            case 51 -> applyEnchant(session, session.selectedEnchant, 0, session.returnScreen);
            default -> {
                // Игнорируем
            }
        }
    }

    private void appendDigit(Session session, char digit) {
        if (session.keypadBuffer.length() < 3) {
            session.keypadBuffer.append(digit);
        }
        reopen(session);
    }

    // === TEXT (виртуальная клавиатура для названия / lore / поиска) ===

    private void startText(Session session, TextMode mode, Screen returnScreen) {
        session.textMode = mode;
        session.returnScreen = returnScreen;
        session.screen = Screen.TEXT;
        session.textBuffer.setLength(0);
        session.keyboardLayout = Layout.EN;
        session.upperCase = false;
        reopen(session);
    }

    private void handleText(Session session, int slot) {
        String character = session.keyChars.get(slot);
        if (character != null) {
            int limit = session.textMode == TextMode.LORE ? 512 : 128;
            if (session.textBuffer.length() + character.length() <= limit) {
                session.textBuffer.append(character);
            }
            reopen(session);
            return;
        }
        switch (slot) {
            case 0, 53 -> {
                session.screen = session.returnScreen;
                reopen(session);
            }
            case 46 -> {
                if (session.textBuffer.length() > 0) {
                    session.textBuffer.setLength(session.textBuffer.length() - 1);
                }
                reopen(session);
            }
            case 47 -> {
                session.textBuffer.setLength(0);
                reopen(session);
            }
            case 48 -> {
                if (session.textBuffer.length() < 512) {
                    session.textBuffer.append(' ');
                }
                reopen(session);
            }
            case 49 -> {
                session.upperCase = !session.upperCase;
                reopen(session);
            }
            case 50 -> {
                session.keyboardLayout = Layout.values()[(session.keyboardLayout.ordinal() + 1) % Layout.values().length];
                reopen(session);
            }
            case 52 -> saveText(session);
            default -> {
                // Игнорируем
            }
        }
    }

    private void saveText(Session session) {
        String text = session.textBuffer.toString();
        switch (session.textMode) {
            case NAME -> {
                ItemStack item = session.target.getInventory().getItemInMainHand();
                if (isEditable(item)) {
                    session.target.getInventory().setItemInMainHand(service.setDisplay(item, text, null));
                    session.target.updateInventory();
                    ConsoleReporter.success(plugin, "[GUI] Название предмета игрока " + session.target.getName()
                            + " обновлено (админ: " + session.viewer.getName() + ")");
                }
                session.screen = Screen.MAIN;
            }
            case LORE -> {
                ItemStack item = session.target.getInventory().getItemInMainHand();
                if (isEditable(item)) {
                    List<String> lines = text.isEmpty()
                            ? Collections.emptyList()
                            : java.util.Arrays.stream(text.split(";", -1)).map(String::trim).toList();
                    session.target.getInventory().setItemInMainHand(service.setDisplay(item, null, lines));
                    session.target.updateInventory();
                    ConsoleReporter.success(plugin, "[GUI] Описание предмета игрока " + session.target.getName()
                            + " обновлено (админ: " + session.viewer.getName() + ")");
                }
                session.screen = Screen.MAIN;
            }
            case SEARCH -> {
                session.search = text.isEmpty() ? null : text.toLowerCase(Locale.ROOT);
                session.page = 0;
                session.screen = Screen.PICKER;
            }
        }
        reopen(session);
    }

    // === Применение зачарования ===

    private void applyEnchant(Session session, String key, int level, Screen returnScreen) {
        ItemStack item = session.target.getInventory().getItemInMainHand();
        if (!isEditable(item)) {
            ConsoleReporter.error(plugin, "[GUI] У игрока " + session.target.getName() + " нет предмета в главной руке");
            return;
        }
        ItemStack updated = service.applyEnchantment(item, key, level);
        session.target.getInventory().setItemInMainHand(updated);
        session.target.updateInventory();
        Integer actual = service.getEnchantments(session.target.getInventory().getItemInMainHand())
                .get(EnchantService.normalizeKey(key));
        boolean ok = level <= 0 ? actual == null : Integer.valueOf(level).equals(actual);
        if (!ok) {
            ConsoleReporter.error(plugin, "[GUI] НЕ подтверждено применение зачарования " + key + " уровня " + level
                    + " у " + session.target.getName() + "; NBT: " + service.getNbt().describeTag(
                    service.getNbt().getLiveNmsHandle(session.target.getInventory().getItemInMainHand())));
        } else if (level <= 0) {
            ConsoleReporter.success(plugin, "[GUI] Зачарование " + key + " снято с предмета игрока "
                    + session.target.getName() + " (админ: " + session.viewer.getName() + ")");
        } else {
            ConsoleReporter.success(plugin, "[GUI] Зачарование " + key + " уровня " + level
                    + " применено к предмету игрока " + session.target.getName()
                    + " (админ: " + session.viewer.getName() + ")");
        }
        session.screen = returnScreen;
        reopen(session);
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

    // === Построение инвентарей ===

    private Inventory build(Session session) {
        boolean nbt = service.getNbt().isAvailable();
        int size = session.screen == Screen.MAIN ? 45 : 54;
        Inventory inventory = Bukkit.createInventory(new Holder(session), size, TITLE);
        Map<String, Integer> current = service.getEnchantments(session.target.getInventory().getItemInMainHand());
        fillBorder(inventory, size);

        switch (session.screen) {
            case MAIN -> buildMain(session, inventory, current, nbt);
            case PICKER -> buildPicker(session, inventory, current);
            case CURRENT -> buildCurrent(session, inventory, current);
            case LEVEL -> buildLevel(session, inventory, current);
            case KEYPAD -> buildKeypad(session, inventory);
            case TEXT -> buildText(session, inventory);
        }
        return inventory;
    }

    private void buildMain(Session session, Inventory inv, Map<String, Integer> current, boolean nbt) {
        inv.setItem(22, session.target.getInventory().getItemInMainHand().clone());
        inv.setItem(10, button(Material.ENCHANTED_BOOK, "&dДобавить / изменить зачарование",
                "&7Все зачарования сервера, включая модные", "&7до 255 уровня, конфликты разрешены"));
        inv.setItem(12, button(Material.BOOKSHELF, "&aТекущие зачарования",
                "&7На предмете: " + current.size(), "&7ЛКМ — уровень, ПКМ — удалить"));
        inv.setItem(14, button(Material.NAME_TAG, "&eНазвание предмета",
                "&7Ввод на клавиатуре в GUI, без курсива"));
        inv.setItem(16, button(Material.WRITTEN_BOOK, "&bОписание (Lore)",
                "&7Строки разделяются ; , без курсива"));
        inv.setItem(30, button(Material.BARRIER, "&cСнять все зачарования"));
        inv.setItem(32, button(Material.CLOCK, "&fОбновить каталог зачарований"));
        inv.setItem(34, button(Material.RED_STAINED_GLASS_PANE, "&cЗакрыть"));
        inv.setItem(40, button(Material.PAPER, "&7Информация",
                "&7Цель: " + session.target.getName(),
                "&7NBT-доступ: " + (nbt ? "&aда" : "&cнет (Bukkit fallback)"),
                "&7Зачарований в каталоге: " + service.getCatalog().size(),
                "&7Результаты операций идут в консоль"));
    }

    private void buildPicker(Session session, Inventory inv, Map<String, Integer> current) {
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
            lore.add("&7ЛКМ: выбрать уровень");
            lore.add("&7ПКМ: уровень 1 | Shift+ПКМ: 255");
            inv.setItem(i, button(Material.ENCHANTED_BOOK, "&d" + entry.getValue(), lore));
        }
        int maxPage = Math.max(0, (entries.size() - 1) / PER_PAGE);
        inv.setItem(45, button(Material.ARROW, "&aПредыдущая страница"));
        inv.setItem(46, button(Material.COMPASS, "&eПоиск",
                "&7Фильтр: " + (session.search == null ? "&8нет" : session.search)));
        inv.setItem(47, button(Material.BOOKSHELF, "&aТекущие зачарования (" + current.size() + ")"));
        inv.setItem(48, button(Material.NAME_TAG, "&eНазвание"));
        inv.setItem(49, button(Material.PAPER, "&fСтраница " + (session.page + 1) + " / " + (maxPage + 1)));
        inv.setItem(50, button(Material.WRITTEN_BOOK, "&bОписание (Lore)"));
        inv.setItem(51, button(Material.CLOCK, "&fОбновить каталог"));
        inv.setItem(52, button(Material.BARRIER, "&cГлавное меню"));
        inv.setItem(53, button(Material.ARROW, "&aСледующая страница"));
    }

    private void buildCurrent(Session session, Inventory inv, Map<String, Integer> current) {
        List<String> keys = new ArrayList<>(current.keySet());
        int start = session.page * PER_PAGE;
        for (int i = 0; i < PER_PAGE; i++) {
            int index = start + i;
            if (index >= keys.size()) {
                break;
            }
            String key = keys.get(index);
            inv.setItem(i, button(Material.ENCHANTED_BOOK,
                    "&d" + service.displayName(key) + " &8" + current.get(key),
                    "&8" + key,
                    "&7ЛКМ: изменить уровень",
                    "&7ПКМ: удалить зачарование"));
        }
        inv.setItem(45, button(Material.ARROW, "&aВсе зачарования"));
        inv.setItem(51, button(Material.CLOCK, "&fОбновить"));
        inv.setItem(52, button(Material.BARRIER, "&cГлавное меню"));
    }

    private void buildLevel(Session session, Inventory inv, Map<String, Integer> current) {
        String key = session.selectedEnchant;
        Integer level = current.get(key);
        inv.setItem(0, button(Material.BARRIER, "&cНазад"));
        inv.setItem(4, button(Material.ENCHANTED_BOOK, "&dУровень: " + service.displayName(key),
                "&8" + key,
                "&7Сейчас: " + (level == null ? "&8нет" : level),
                "&7Выберите кнопку уровня ниже"));

        Map<Integer, Integer> quick = quickLevelSlots();
        for (Map.Entry<Integer, Integer> entry : quick.entrySet()) {
            int value = entry.getValue();
            Material icon = value >= 100 ? Material.BEACON : value >= 30 ? Material.DIAMOND : Material.EMERALD;
            inv.setItem(entry.getKey(), button(icon, "&aУровень " + value, "&7Применить " + value));
        }

        inv.setItem(45, button(Material.BARRIER, "&cНазад"));
        inv.setItem(47, button(Material.GOLD_INGOT, "&eМакс. ваниль: " + vanillaMaxLevel(key),
                "&7Максимальный уровень по Bukkit"));
        inv.setItem(49, button(Material.ANVIL, "&bВвести уровень (1-255)",
                "&7Цифровая клавиатура в GUI",
                "&7Текущий ввод: " + (session.keypadBuffer.isEmpty() ? "&8-" : session.keypadBuffer)));
        inv.setItem(51, button(Material.RED_STAINED_GLASS_PANE, "&cУдалить (0)"));
        inv.setItem(53, button(Material.BARRIER, "&cНазад"));
    }

    private void buildKeypad(Session session, Inventory inv) {
        String value = session.keypadBuffer.toString();
        inv.setItem(0, button(Material.BARRIER, "&cНазад"));
        inv.setItem(13, button(Material.PAPER, "&fУровень: " + (value.isEmpty() ? "&8-" : "&a" + value),
                "&7" + service.displayName(session.selectedEnchant),
                "&8" + session.selectedEnchant,
                "&7Введите число от 1 до 255"));

        inv.setItem(10, button(Material.EMERALD, "&f1"));
        inv.setItem(11, button(Material.EMERALD, "&f2"));
        inv.setItem(12, button(Material.EMERALD, "&f3"));
        inv.setItem(19, button(Material.EMERALD, "&f4"));
        inv.setItem(20, button(Material.EMERALD, "&f5"));
        inv.setItem(21, button(Material.EMERALD, "&f6"));
        inv.setItem(28, button(Material.EMERALD, "&f7"));
        inv.setItem(29, button(Material.EMERALD, "&f8"));
        inv.setItem(30, button(Material.EMERALD, "&f9"));
        inv.setItem(37, button(Material.ARROW, "&cСтереть последнюю"));
        inv.setItem(38, button(Material.EMERALD, "&f0"));
        inv.setItem(39, button(Material.BARRIER, "&cОчистить"));

        inv.setItem(45, button(Material.BARRIER, "&cНазад"));
        inv.setItem(49, button(Material.DIAMOND_BLOCK, "&aПрименить (1-255)"));
        inv.setItem(51, button(Material.RED_STAINED_GLASS_PANE, "&cУдалить (0)"));
        inv.setItem(53, button(Material.BARRIER, "&cНазад"));
    }

    private void buildText(Session session, Inventory inv) {
        session.keyChars.clear();
        String typed = session.textBuffer.toString();
        String caption = switch (session.textMode) {
            case NAME -> "Название предмета";
            case LORE -> "Описание (Lore, ; = новая строка)";
            case SEARCH -> "Поиск зачарования";
        };
        List<String> preview = new ArrayList<>();
        preview.add("&7" + caption);
        String shown = typed.length() > 96 ? typed.substring(typed.length() - 96) : typed;
        preview.add(shown.isEmpty() ? "&8(пусто)" : "&f" + shown.replace('&', '§'));
        preview.add("&7Кнопка справа: раскладка &eEN / RU / СИМВ / ЦВЕТА");
        preview.add("&7&lПримечание: текст сохраняется без курсива");

        inv.setItem(0, button(Material.BARRIER, "&cОтмена / Назад"));
        inv.setItem(4, button(Material.NAME_TAG, "&e" + caption, preview));

        String layoutName = switch (session.keyboardLayout) {
            case EN -> "EN";
            case RU -> "RU";
            case SYM -> "СИМВ";
            case COL -> "ЦВЕТА";
        };
        String layoutChars = switch (session.keyboardLayout) {
            case EN -> session.upperCase
                    ? "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
                    : "abcdefghijklmnopqrstuvwxyz";
            case RU -> session.upperCase
                    ? "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ"
                    : "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
            case SYM -> "0123456789&;-_.,!?:()[]\"'+=/#@%«»*";
            case COL -> buildColorChars();
        };

        int slot = 9;
        for (int i = 0; i < layoutChars.length() && slot < 45; i++) {
            char c = layoutChars.charAt(i);
            String ch = String.valueOf(c);
            String label = switch (c) {
                case '&' -> "&d&";
                case ';' -> "&e; (строка)";
                default -> ch;
            };
            inv.setItem(slot, button(Material.WHITE_STAINED_GLASS_PANE, "&f" + label));
            session.keyChars.put(slot, ch);
            slot++;
        }

        inv.setItem(45, button(Material.BARRIER, "&cНазад"));
        inv.setItem(46, button(Material.ARROW, "&c⌫ Стереть"));
        inv.setItem(47, button(Material.BARRIER, "&cОчистить всё"));
        inv.setItem(48, button(Material.PAPER, "&fПробел"));
        inv.setItem(49, button(Material.LEVER, "&eРегистр: " + (session.upperCase ? "ЗАГЛАВНЫЕ" : "строчные")));
        inv.setItem(50, button(Material.CLOCK, "&bРаскладка: " + layoutName));
        inv.setItem(52, button(Material.EMERALD, "&aСохранить"));
        inv.setItem(53, button(Material.BARRIER, "&cНазад"));
    }

    private static String buildColorChars() {
        return "&0&1&2&3&4&5&6&7&8&9&a&b&c&d&e&f&r&l&o;";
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

    private enum Screen { MAIN, PICKER, CURRENT, LEVEL, KEYPAD, TEXT }
    private enum TextMode { NAME, LORE, SEARCH }
    private enum Layout { EN, RU, SYM, COL }

    private static final class Session {
        final Player viewer;
        Player target;
        Screen screen = Screen.MAIN;
        Screen returnScreen = Screen.MAIN;
        int page = 0;
        String search;
        String selectedEnchant;
        TextMode textMode = TextMode.NAME;
        Layout keyboardLayout = Layout.EN;
        boolean upperCase = false;
        final StringBuilder textBuffer = new StringBuilder();
        final StringBuilder keypadBuffer = new StringBuilder();
        final Map<Integer, String> keyChars = new HashMap<>();
        Inventory currentInventory;
        boolean reopening;

        Session(Player viewer, Player target) {
            this.viewer = viewer;
            this.target = target;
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

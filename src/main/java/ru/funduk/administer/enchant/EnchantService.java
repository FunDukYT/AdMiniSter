package ru.funduk.administer.enchant;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Операции с зачарованиями и отображением предметов.
 * Основной путь — прямая запись в NBT (любые ключи, любые уровни 1..255, конфликты разрешены,
 * имя и lore без курсива). Резервный путь — стандартный Bukkit ItemMeta.
 */
public final class EnchantService {

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY_PATTERN = Pattern.compile("&([0-9a-fA-Fk-oK-OrR])");
    private static final Pattern RESOURCE_KEY_PATTERN = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private static final Map<String, String> RUSSIAN_NAMES = createRussianNames();

    private final NbtItemAccess nbt;
    private Map<String, String> catalog = new TreeMap<>();

    public EnchantService(NbtItemAccess nbt) {
        this.nbt = nbt;
        refreshCatalog();
    }

    public NbtItemAccess getNbt() {
        return nbt;
    }

    public Map<String, String> getCatalog() {
        return Collections.unmodifiableMap(catalog);
    }

    public String displayName(String key) {
        String normalized = normalizeKey(key);
        return catalog.getOrDefault(normalized, prettyKey(normalized));
    }

    /** Пересобирает каталог всех зачарований сервера (vanilla + моды) с русскими названиями. */
    public void refreshCatalog() {
        Map<String, String> found = new TreeMap<>();

        // 1) Все зачарования, известные Bukkit (на Mohist сюда попадают и многие модные)
        for (Enchantment enchantment : Enchantment.values()) {
            String key = bukkitKey(enchantment);
            if (key != null) {
                found.putIfAbsent(key, nameForKey(key));
            }
        }

        // 2) Полный реестр NMS: включает ВСЕ зачарования, зарегистрированные на сервере,
        //    даже те, для которых нет Bukkit-обёртки (Forge-моды на Mohist).
        for (String key : discoverNmsKeys()) {
            found.putIfAbsent(key, nameForKey(key));
        }

        this.catalog = found;
    }

    private static String nameForKey(String key) {
        String normalized = normalizeKey(key);
        String ru = RUSSIAN_NAMES.get(normalized);
        return ru != null ? ru : prettyKey(normalized);
    }

    public static String normalizeKey(String raw) {
        if (raw == null) {
            return "";
        }
        String key = raw.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            return "";
        }
        return key.contains(":") ? key : "minecraft:" + key;
    }

    private static String bukkitKey(Enchantment enchantment) {
        try {
            Method getKey = enchantment.getClass().getMethod("getKey");
            Object key = getKey.invoke(enchantment);
            if (key != null) {
                return normalizeKey(key.toString());
            }
        } catch (Throwable ignored) {
            // Старые сборки API
        }
        try {
            String legacy = enchantment.getName();
            return legacy == null ? null : normalizeKey(legacy);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Set<String> discoverNmsKeys() {
        try {
            Class<?> builtInRegistries = Class.forName("net.minecraft.core.registries.BuiltInRegistries");
            Object registry = null;
            for (Field field : builtInRegistries.getFields()) {
                if (Modifier.isStatic(field.getModifiers())
                        && field.getName().equalsIgnoreCase("ENCHANTMENT")) {
                    registry = field.get(null);
                    break;
                }
            }
            if (registry == null) {
                for (Field field : builtInRegistries.getFields()) {
                    if (Modifier.isStatic(field.getModifiers())
                            && field.getType().getSimpleName().toLowerCase(Locale.ROOT).contains("registry")
                            && field.getGenericType().toString().toLowerCase(Locale.ROOT).contains("enchantment")) {
                        registry = field.get(null);
                        break;
                    }
                }
            }
            if (registry == null) {
                return Collections.emptySet();
            }
            Set<String> best = Collections.emptySet();
            for (Method method : registry.getClass().getMethods()) {
                if (method.getParameterCount() != 0 || !Set.class.isAssignableFrom(method.getReturnType())) {
                    continue;
                }
                Object result = method.invoke(registry);
                if (!(result instanceof Set<?>)) {
                    continue;
                }
                Set<String> keys = new java.util.LinkedHashSet<>();
                for (Object element : (Set<?>) result) {
                    if (element != null) {
                        String text = element.toString().toLowerCase(Locale.ROOT);
                        // ResourceLocation: "namespace:path" (не Map.Entry с "=" и не Object.toString)
                        if (RESOURCE_KEY_PATTERN.matcher(text).matches()) {
                            keys.add(text);
                        }
                    }
                }
                if (keys.size() > best.size()) {
                    best = keys;
                }
                if (method.getName().equals("keySet") && !keys.isEmpty()) {
                    return keys;
                }
            }
            return best;
        } catch (Throwable ignored) {
            // Реестр недоступен — работаем с каталогом Bukkit
        }
        return Collections.emptySet();
    }

    private static String prettyKey(String key) {
        String normalized = normalizeKey(key);
        String[] parts = normalized.split(":", 2);
        String path = parts.length > 1 ? parts[1] : parts[0];
        String namespace = parts.length > 1 ? parts[0] : "minecraft";
        StringBuilder result = new StringBuilder();
        for (String word : path.split("[_.\\-]+")) {
            if (word.isEmpty()) {
                continue;
            }
            if (result.length() > 0) {
                result.append(' ');
            }
            result.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        if (result.length() == 0) {
            result.append(normalized);
        }
        if (!"minecraft".equals(namespace)) {
            result.append(" [").append(namespace).append(']');
        }
        return result.toString();
    }

    private static String enchantmentsKey(ItemStack item) {
        return item.getType() == Material.ENCHANTED_BOOK
                ? NbtItemAccess.STORED_ENCHANTMENTS_KEY
                : NbtItemAccess.ENCHANTMENTS_KEY;
    }

    /** Возвращает все зачарования предмета: ключ (namespace:path) -> уровень (1..255). */
    public Map<String, Integer> getEnchantments(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return new LinkedHashMap<>();
        }
        if (nbt.isAvailable()) {
            try {
                return readNbtEnchantments(item);
            } catch (Throwable ex) {
                // Переходим к резервному пути
            }
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            for (Map.Entry<Enchantment, Integer> entry : meta.getEnchants().entrySet()) {
                String key = bukkitKey(entry.getKey());
                if (key != null) {
                    result.put(key, entry.getValue());
                }
            }
        }
        return result;
    }

    private Map<String, Integer> readNbtEnchantments(ItemStack item) {
        Map<String, Integer> result = new LinkedHashMap<>();
        Object nmsItem = nbt.toNms(item);
        Object tag = nbt.invokeGetTag(nmsItem);
        if (tag == null) {
            return result;
        }
        Object list = nbt.getList(tag, enchantmentsKey(item));
        if (list == null) {
            return result;
        }
        int size = nbt.listSize(list);
        for (int i = 0; i < size; i++) {
            Object entry = nbt.listGetCompound(list, i);
            String id = nbt.getString(entry, "id");
            int level = nbt.getShort(entry, "lvl");
            if (id != null && !id.isEmpty() && level > 0) {
                result.put(normalizeKey(id), level);
            }
        }
        return result;
    }

    public ItemStack applyEnchantment(ItemStack item, String rawKey, int level) {
        return replaceEnchantments(item, Collections.singletonMap(normalizeKey(rawKey), level));
    }

    public ItemStack clearEnchantments(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return item;
        }
        if (nbt.isAvailable()) {
            Object nmsItem = nbt.getLiveNmsHandle(item);
            Object tag = nbt.invokeGetTag(nmsItem);
            if (tag != null) {
                nbt.removeKey(tag, enchantmentsKey(item));
            }
            return nbt.toBukkit(nmsItem);
        }
        ItemStack copy = item.clone();
        ItemMeta meta = copy.getItemMeta();
        if (meta != null) {
            for (Enchantment enchantment : new ArrayList<>(meta.getEnchants().keySet())) {
                meta.removeEnchant(enchantment);
            }
            copy.setItemMeta(meta);
        }
        return copy;
    }

    /** Устанавливает точный набор зачарований, добавляя/обновляя переданные (level=0 удаляет). */
    public ItemStack replaceEnchantments(ItemStack item, Map<String, Integer> desired) {
        if (item == null || item.getType().isAir()) {
            return item;
        }
        Map<String, Integer> old = getEnchantments(item);
        Map<String, Integer> next = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : desired.entrySet()) {
            String key = normalizeKey(entry.getKey());
            int level = entry.getValue();
            if (key.isEmpty()) {
                continue;
            }
            if (level <= 0) {
                old.remove(key);
            } else {
                next.put(key, Math.min(255, level));
            }
        }
        old.putAll(next);

        if (nbt.isAvailable()) {
            Object nmsItem = nbt.getLiveNmsHandle(item);
            Object tag = nbt.getOrCreateCompound(nmsItem);
            String listKey = enchantmentsKey(item);
            Object list = nbt.newList();
            for (Map.Entry<String, Integer> entry : old.entrySet()) {
                Object compound = nbt.newCompound();
                nbt.putString(compound, "id", entry.getKey());
                nbt.putShort(compound, "lvl", (short) Math.min(255, Math.max(1, entry.getValue())));
                nbt.listAdd(list, compound);
            }
            if (old.isEmpty()) {
                nbt.removeKey(tag, listKey);
            } else {
                nbt.putTag(tag, listKey, list);
            }
            return nbt.toBukkit(nmsItem);
        }

        // Резервный путь только через Bukkit API
        ItemStack copy = item.clone();
        ItemMeta meta = copy.getItemMeta();
        if (meta == null) {
            return copy;
        }
        for (Enchantment enchantment : new ArrayList<>(meta.getEnchants().keySet())) {
            meta.removeEnchant(enchantment);
        }
        for (Map.Entry<String, Integer> entry : old.entrySet()) {
            try {
                NamespacedKey namespacedKey = NamespacedKey.fromString(entry.getKey());
                Enchantment enchantment = namespacedKey == null ? null : Enchantment.getByKey(namespacedKey);
                if (enchantment != null) {
                    meta.addEnchant(enchantment, entry.getValue(), true);
                }
            } catch (Throwable ignored) {
                // Зачарование недоступно через Bukkit API
            }
        }
        copy.setItemMeta(meta);
        return copy;
    }

    /**
     * Меняет название и/или описание, сохраняя ВСЕ зачарования.
     * При доступном NBT пишет JSON-компоненты с "italic":false (без курсива)
     * напрямую в display.Name / display.Lore.
     */
    public ItemStack setDisplay(ItemStack item, String displayNameOrNull, List<String> loreOrNull) {
        if (item == null || item.getType().isAir()) {
            return item;
        }
        if (nbt.isAvailable()) {
            Object nmsItem = nbt.getLiveNmsHandle(item);
            Object tag = nbt.getOrCreateCompound(nmsItem);
            // getCompound() может вернуть новый отсоединённый тег, если ключа нет —
            // поэтому проверяем наличие через get(String).
            Object display = nbt.getTag(tag, "display");
            if (display == null) {
                display = nbt.newCompound();
                nbt.putTag(tag, "display", display);
            }
            if (displayNameOrNull != null) {
                if (displayNameOrNull.isEmpty()) {
                    nbt.removeKey(display, "Name");
                } else {
                    nbt.putString(display, "Name", toJsonComponent(displayNameOrNull));
                }
            }
            if (loreOrNull != null) {
                if (loreOrNull.isEmpty()) {
                    nbt.removeKey(display, "Lore");
                } else {
                    Object loreList = nbt.newList();
                    for (String line : loreOrNull) {
                        nbt.listAdd(loreList, nbt.newStringTag(toJsonComponent(line)));
                    }
                    nbt.putTag(display, "Lore", loreList);
                }
            }
            if (nbt.getTag(display, "Name") == null && nbt.getTag(display, "Lore") == null) {
                nbt.removeKey(tag, "display");
            }
            return nbt.toBukkit(nmsItem);
        }

        // Резервный путь через Bukkit ItemMeta с сохранением зачарований
        Map<String, Integer> enchants = getEnchantments(item);
        ItemStack result = item.clone();
        ItemMeta meta = result.getItemMeta();
        if (meta != null) {
            String nameJson = displayNameOrNull == null ? null
                    : (displayNameOrNull.isEmpty() ? "" : toJsonComponent(displayNameOrNull));
            List<String> loreJsons = loreOrNull == null ? null
                    : (loreOrNull.isEmpty() ? Collections.emptyList()
                    : loreOrNull.stream().map(EnchantService::toJsonComponent).toList());
            if (!applyAdventureDisplay(meta, nameJson, loreJsons)) {
                // Последний резерв: обычный legacy-метод (на 1.20.1 может давать курсив)
                if (displayNameOrNull != null) {
                    meta.setDisplayName(displayNameOrNull.isEmpty() ? null : colorize(displayNameOrNull));
                }
                if (loreOrNull != null) {
                    if (loreOrNull.isEmpty()) {
                        meta.setLore(null);
                    } else {
                        List<String> colored = new ArrayList<>(loreOrNull.size());
                        for (String line : loreOrNull) {
                            colored.add(colorize(line));
                        }
                        meta.setLore(colored);
                    }
                }
            }
            result.setItemMeta(meta);
        }
        return replaceEnchantments(result, enchants);
    }

    /**
     * Если у сервера есть Adventure API (Paper/Mohist), задаёт имя/lore через
     * Component с "italic":false из нашего JSON — без курсива даже без NBT-доступа.
     */
    private static boolean applyAdventureDisplay(ItemMeta meta, String nameJson, List<String> loreJsons) {
        if (nameJson == null && loreJsons == null) {
            return true;
        }
        try {
            Class<?> componentInterface = Class.forName("net.kyori.adventure.text.Component");
            Class<?> serializerClass = Class.forName("net.kyori.adventure.text.serializer.gson.GsonComponentSerializer");
            Object serializer = serializerClass.getMethod("gson").invoke(null);
            Method deserialize = serializerClass.getMethod("deserialize", String.class);

            Method displayMethod = null;
            Method loreMethod = null;
            for (Method method : meta.getClass().getMethods()) {
                if (method.getParameterCount() != 1) {
                    continue;
                }
                if (method.getName().equals("displayName")
                        && componentInterface.isAssignableFrom(method.getParameterTypes()[0])) {
                    displayMethod = method;
                } else if (method.getName().equals("lore")
                        && List.class.isAssignableFrom(method.getParameterTypes()[0])) {
                    loreMethod = method;
                }
            }
            if (nameJson != null && displayMethod == null) {
                return false;
            }
            if (loreJsons != null && loreMethod == null) {
                return false;
            }
            if (nameJson != null) {
                displayMethod.invoke(meta, nameJson.isEmpty() ? null : deserialize.invoke(serializer, nameJson));
            }
            if (loreJsons != null) {
                List<Object> components = new ArrayList<>(loreJsons.size());
                for (String json : loreJsons) {
                    components.add(deserialize.invoke(serializer, json));
                }
                loreMethod.invoke(meta, components);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Преобразует текст с &-кодами в JSON text-компонент Minecraft с italic=false по умолчанию. */
    public static String toJsonComponent(String raw) {
        String legacy = colorize(raw);

        // Minecraft 1.20.1 Component.Serializer требует поле "text" в корневом объекте,
        // иначе JSON не распознаётся как TextComponent и имя не отображается.
        StringBuilder result = new StringBuilder("{\"text\":\"\",\"italic\":false,\"extra\":[");
        StringBuilder current = new StringBuilder();
        String color = null;
        boolean bold = false;
        boolean italic = false;
        boolean underlined = false;
        boolean strikethrough = false;
        boolean obfuscated = false;
        boolean first = true;

        int i = 0;
        while (i < legacy.length()) {
            char c = legacy.charAt(i);
            if (c == '§' && i + 1 < legacy.length()) {
                char code = Character.toLowerCase(legacy.charAt(i + 1));
                boolean styleChanged = flushSegment(result, current, color, bold, italic, underlined, strikethrough, obfuscated, first);
                first = first && !styleChanged;
                if (code >= '0' && code <= '9') {
                    color = LEGACY_COLORS[code - '0'];
                    bold = italic = underlined = strikethrough = obfuscated = false;
                } else if (code >= 'a' && code <= 'f') {
                    color = LEGACY_COLORS[code - 'a' + 10];
                    bold = italic = underlined = strikethrough = obfuscated = false;
                } else if (code == 'x' && i + 13 < legacy.length()
                        && legacy.charAt(i + 2) == '§' && legacy.charAt(i + 4) == '§'
                        && legacy.charAt(i + 6) == '§' && legacy.charAt(i + 8) == '§'
                        && legacy.charAt(i + 10) == '§' && legacy.charAt(i + 12) == '§') {
                    color = "#" + "" + legacy.charAt(i + 3) + legacy.charAt(i + 5)
                            + legacy.charAt(i + 7) + legacy.charAt(i + 9)
                            + legacy.charAt(i + 11) + legacy.charAt(i + 13);
                    bold = italic = underlined = strikethrough = obfuscated = false;
                    i += 13;
                } else if (code == 'l') {
                    bold = true;
                } else if (code == 'o') {
                    italic = true;
                } else if (code == 'n') {
                    underlined = true;
                } else if (code == 'm') {
                    strikethrough = true;
                } else if (code == 'k') {
                    obfuscated = true;
                } else if (code == 'r') {
                    color = null;
                    bold = italic = underlined = strikethrough = obfuscated = false;
                } else {
                    // Неизвестный код: оставляем как обычный текст
                    current.append('§').append(code);
                    i++;
                    continue;
                }
                i += 2;
                continue;
            }
            current.append(c);
            i++;
        }
        flushSegment(result, current, color, bold, italic, underlined, strikethrough, obfuscated, first);
        result.append("]}");
        return result.toString();
    }

    private static boolean flushSegment(StringBuilder out, StringBuilder text, String color,
                                        boolean bold, boolean italic, boolean underlined,
                                        boolean strikethrough, boolean obfuscated, boolean first) {
        if (text.length() == 0) {
            return false;
        }
        if (!first) {
            out.append(',');
        }
        out.append("{\"text\":").append(jsonEscape(text.toString()));
        if (color != null) {
            out.append(",\"color\":\"").append(color).append('"');
        }
        if (bold) {
            out.append(",\"bold\":true");
        }
        if (italic) {
            out.append(",\"italic\":true");
        } else {
            out.append(",\"italic\":false");
        }
        if (underlined) {
            out.append(",\"underlined\":true");
        }
        if (strikethrough) {
            out.append(",\"strikethrough\":true");
        }
        if (obfuscated) {
            out.append(",\"obfuscated\":true");
        }
        out.append('}');
        text.setLength(0);
        return true;
    }

    private static String jsonEscape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    private static final String[] LEGACY_COLORS = {
            "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
            "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple",
            "yellow", "white"
    };

    public static String colorize(String text) {
        if (text == null) {
            return "";
        }
        Matcher hex = HEX_PATTERN.matcher(text);
        StringBuffer hexOut = new StringBuffer();
        while (hex.find()) {
            StringBuilder legacyHex = new StringBuilder("§x");
            for (char c : hex.group(1).toLowerCase(Locale.ROOT).toCharArray()) {
                legacyHex.append('§').append(c);
            }
            hex.appendReplacement(hexOut, Matcher.quoteReplacement(legacyHex.toString()));
        }
        hex.appendTail(hexOut);
        return LEGACY_PATTERN.matcher(hexOut.toString()).replaceAll("§$1");
    }

    private static Map<String, String> createRussianNames() {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("minecraft:protection", "Защита");
        names.put("minecraft:fire_protection", "Огнезащита");
        names.put("minecraft:feather_falling", "Невесомость");
        names.put("minecraft:blast_protection", "Взрывозащита");
        names.put("minecraft:projectile_protection", "Защита от стрел");
        names.put("minecraft:respiration", "Подводное дыхание");
        names.put("minecraft:aqua_affinity", "Подводное зрение");
        names.put("minecraft:thorns", "Шипы");
        names.put("minecraft:depth_strider", "Скороход");
        names.put("minecraft:frost_walker", "Ходьба по льду");
        names.put("minecraft:binding_curse", "Проклятие привязки");
        names.put("minecraft:soul_speed", "Скорость по душам");
        names.put("minecraft:swift_sneak", "Быстрый крадущийся шаг");
        names.put("minecraft:sharpness", "Острота");
        names.put("minecraft:smite", "Кара");
        names.put("minecraft:bane_of_arthropods", "Гроза членистоногих");
        names.put("minecraft:knockback", "Отталкивание");
        names.put("minecraft:fire_aspect", "Зажигание");
        names.put("minecraft:looting", "Добыча");
        names.put("minecraft:sweeping_edge", "Размашистый удар");
        names.put("minecraft:efficiency", "Эффективность");
        names.put("minecraft:silk_touch", "Шёлковое касание");
        names.put("minecraft:fortune", "Удача");
        names.put("minecraft:power", "Сила");
        names.put("minecraft:punch", "Пробитие");
        names.put("minecraft:flame", "Пламя");
        names.put("minecraft:infinity", "Бесконечность");
        names.put("minecraft:luck_of_the_sea", "Морская удача");
        names.put("minecraft:lure", "Приманка");
        names.put("minecraft:loyalty", "Верность");
        names.put("minecraft:impaling", "Пронзание");
        names.put("minecraft:riptide", "Течение");
        names.put("minecraft:channeling", "Громовержец");
        names.put("minecraft:multishot", "Многострельность");
        names.put("minecraft:quick_charge", "Быстрая перезарядка");
        names.put("minecraft:piercing", "Заострение");
        names.put("minecraft:mending", "Починка");
        names.put("minecraft:vanishing_curse", "Проклятие исчезновения");
        return names;
    }
}

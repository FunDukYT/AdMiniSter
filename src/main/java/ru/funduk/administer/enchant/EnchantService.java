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
 * Основной путь — прямая запись в NBT (любые ключи, любые уровни 1..255, конфликты разрешены).
 * Резервный путь — стандартный Bukkit ItemMeta, если доступ к NMS недоступен.
 */
public final class EnchantService {

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY_PATTERN = Pattern.compile("&([0-9a-fA-Fk-oK-OrR])");
    private static final Pattern RESOURCE_KEY_PATTERN = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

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
        String name = catalog.get(normalizeKey(key));
        return name == null ? prettyKey(key) : name;
    }

    /** Пересобирает каталог всех зачарований сервера (vanilla + моды). */
    public void refreshCatalog() {
        Map<String, String> found = new TreeMap<>();

        // 1) Все зачарования, известные Bukkit (на Mohist сюда попадают и многие модные)
        for (Enchantment enchantment : Enchantment.values()) {
            String key = bukkitKey(enchantment);
            if (key == null) {
                continue;
            }
            found.putIfAbsent(key, prettyKey(key));
        }

        // 2) Полный реестр NMS: включает ВСЕ зачарования, зарегистрированные на сервере,
        //    даже те, для которых нет Bukkit-обёртки (Forge-моды на Mohist).
        for (String key : discoverNmsKeys()) {
            found.putIfAbsent(key, prettyKey(key));
        }

        this.catalog = found;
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
            if (key instanceof NamespacedKey) {
                return ((NamespacedKey) key).toString();
            }
            if (key != null) {
                return key.toString();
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
            Object nmsItem = nbt.toNms(item);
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

    /** Устанавливает точный набор зачарований, полностью заменяя прежний. level=0 удаляет зачарование. */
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
            Object nmsItem = nbt.toNms(item);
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

    /** Меняет название и/или описание, сохраняя ВСЕ зачарования (включая модные). */
    public ItemStack setDisplay(ItemStack item, String displayNameOrNull, List<String> loreOrNull) {
        if (item == null || item.getType().isAir()) {
            return item;
        }
        Map<String, Integer> enchants = getEnchantments(item);
        ItemStack result = item.clone();
        ItemMeta meta = result.getItemMeta();
        if (meta != null) {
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
            result.setItemMeta(meta);
        }
        return replaceEnchantments(result, enchants);
    }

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
}

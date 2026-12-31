package ru.funduk.administer.locate;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import ru.funduk.administer.ConsoleReporter;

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
 * Каталог всех биомов/структур сервера (включая моды) и поиск координат
 * через встроенную команду /locate с перехватом ответа (без вывода игроку).
 * Встроенная команда Minecraft /locate НЕ заменяется и НЕ модифицируется.
 */
public final class LocateService {

    private static final Pattern RESOURCE_KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern COORDS = Pattern.compile("\\[(-?\\d+),\\s*([^,]+),\\s*(-?\\d+)\\]");

    private final Plugin plugin;
    private Map<String, String> biomes = new TreeMap<>();
    private Map<String, String> structures = new TreeMap<>();

    public LocateService(Plugin plugin) {
        this.plugin = plugin;
        refreshCatalog();
    }

    public Map<String, String> getBiomes() {
        return Collections.unmodifiableMap(biomes);
    }

    public Map<String, String> getStructures() {
        return Collections.unmodifiableMap(structures);
    }

    public void refreshCatalog() {
        Map<String, String> foundBiomes = new TreeMap<>();
        Map<String, String> foundStructures = new TreeMap<>();
        Map<String, Set<String>> registries = discoverRegistries();

        for (String key : registries.getOrDefault("BIOME", Collections.emptySet())) {
            foundBiomes.put(key, pretty(key));
        }
        for (String key : registries.getOrDefault("STRUCTURE_TYPE", Collections.emptySet())) {
            foundStructures.put(key, pretty(key));
        }
        for (String key : registries.getOrDefault("STRUCTURE", Collections.emptySet())) {
            foundStructures.putIfAbsent(key, pretty(key));
        }

        // В 1.20.1 биомы и структуры датапаков живут в динамических реестрах,
        // доступных через Bukkit Registry (включая зарегистрированные модами).
        try {
            for (org.bukkit.block.Biome biome : org.bukkit.Registry.BIOME) {
                if (biome.getKey() != null) {
                    String key = biome.getKey().toString().toLowerCase(Locale.ROOT);
                    foundBiomes.put(key, pretty(key));
                }
            }
        } catch (Throwable ignored) {
            // Реестр Bukkit недоступен
        }
        try {
            for (org.bukkit.generator.structure.StructureType type : org.bukkit.Registry.STRUCTURE_TYPE) {
                if (type.getKey() != null) {
                    String key = type.getKey().toString().toLowerCase(Locale.ROOT);
                    foundStructures.put(key, pretty(key));
                }
            }
            for (org.bukkit.generator.structure.Structure structure : org.bukkit.Registry.STRUCTURE) {
                if (structure.getKey() != null) {
                    String key = structure.getKey().toString().toLowerCase(Locale.ROOT);
                    foundStructures.putIfAbsent(key, pretty(key));
                }
            }
        } catch (Throwable ignored) {
            // Реестр Bukkit недоступен
        }

        // Динамические реестры мира (datapack + Forge-моды на Mohist):
        // BuiltInRegistries не содержит BIOME / CONFIGURED_STRUCTURE в 1.20.1.
        discoverWorldRegistries(foundBiomes, foundStructures);

        this.biomes = foundBiomes;
        this.structures = foundStructures;
    }

    /** Достаёт биомы и структуры из реального реестра мира (включая модные). */
    private static void discoverWorldRegistries(Map<String, String> biomes, Map<String, String> structures) {
        try {
            java.util.List<org.bukkit.World> worlds = new ArrayList<>(Bukkit.getWorlds());
            if (worlds.isEmpty()) {
                return;
            }
            Object bukkitWorld = worlds.get(0);
            Method getHandle = null;
            for (Method method : bukkitWorld.getClass().getMethods()) {
                if (method.getParameterCount() == 0
                        && method.getReturnType().getName().toLowerCase(Locale.ROOT).contains("serverlevel")) {
                    getHandle = method;
                    break;
                }
            }
            if (getHandle == null) {
                getHandle = bukkitWorld.getClass().getMethod("getHandle");
            }
            Object serverLevel = getHandle.invoke(bukkitWorld);

            // На Mohist/Forge метод registryAccess обфусцирован — ищем по возвращаемому типу.
            Object registryAccess = null;
            for (Class<?> c = serverLevel.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Method method : c.getMethods()) {
                    if (method.getParameterCount() == 0
                            && method.getReturnType().getSimpleName().toLowerCase(Locale.ROOT).contains("registryaccess")) {
                        registryAccess = method.invoke(serverLevel);
                        break;
                    }
                }
                if (registryAccess != null) {
                    break;
                }
            }
            if (registryAccess == null) {
                return;
            }

            Class<?> registries = Class.forName("net.minecraft.core.registries.Registries");
            Class<?> registryKeyClass = Class.forName("net.minecraft.core.RegistryKey");

            for (Field field : registries.getFields()) {
                if (!Modifier.isStatic(field.getModifiers())
                        || !registryKeyClass.isAssignableFrom(field.getType())) {
                    continue;
                }
                String descriptor = (field.getName() + " " + field.getGenericType().toString()).toUpperCase(Locale.ROOT);
                boolean isBiome = descriptor.contains("BIOME") && !descriptor.contains("SOURCE");
                boolean isStructure = descriptor.contains("STRUCTURE");
                if (!isBiome && !isStructure) {
                    continue;
                }
                Object key = field.get(null);
                Object registry = readDynamicRegistry(registryAccess, key, registryKeyClass);
                if (registry == null) {
                    continue;
                }
                for (String k : readRegistryKeys(registry)) {
                    if (isBiome) {
                        biomes.put(k, pretty(k));
                    }
                    if (isStructure) {
                        structures.put(k, pretty(k));
                    }
                }
            }
        } catch (Throwable ignored) {
            // Динамические реестры недоступны — используем стандартные
        }
    }

    private static Object readDynamicRegistry(Object registryAccess, Object key, Class<?> registryKeyClass) {
        for (Method method : registryAccess.getClass().getMethods()) {
            if (method.getParameterCount() != 1
                    || !method.getParameterTypes()[0].isAssignableFrom(registryKeyClass)) {
                continue;
            }
            Class<?> ret = method.getReturnType();
            if (!ret.getName().toLowerCase(Locale.ROOT).contains("registry")
                    && !java.util.Optional.class.isAssignableFrom(ret)) {
                continue;
            }
            try {
                Object value = method.invoke(registryAccess, key);
                if (value instanceof java.util.Optional<?> opt) {
                    return opt.orElse(null);
                }
                if (value != null) {
                    return value;
                }
            } catch (Throwable ignored) {
                // Ключ другого реестра
            }
        }
        return null;
    }

    private static Map<String, Set<String>> discoverRegistries() {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        try {
            Class<?> builtIn = Class.forName("net.minecraft.core.registries.BuiltInRegistries");
            for (Field field : builtIn.getFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String name = field.getName().toUpperCase(Locale.ROOT);
                if (!name.contains("BIOME") && !name.contains("STRUCTURE")) {
                    continue;
                }
                Object registry = field.get(null);
                if (registry == null) {
                    continue;
                }
                Set<String> keys = readRegistryKeys(registry);
                if (!keys.isEmpty()) {
                    result.put(name, keys);
                }
            }
        } catch (Throwable ignored) {
            // Каталог останется пустым, если реестры недоступны
        }
        return result;
    }

    private static Set<String> readRegistryKeys(Object registry) {
        Set<String> best = Collections.emptySet();
        for (Method method : registry.getClass().getMethods()) {
            if (method.getParameterCount() != 0 || !Set.class.isAssignableFrom(method.getReturnType())) {
                continue;
            }
            try {
                Object value = method.invoke(registry);
                if (!(value instanceof Set<?>)) {
                    continue;
                }
                Set<String> keys = new java.util.LinkedHashSet<>();
                for (Object element : (Set<?>) value) {
                    if (element != null) {
                        String text = element.toString().toLowerCase(Locale.ROOT);
                        if (RESOURCE_KEY.matcher(text).matches()) {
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
            } catch (Throwable ignored) {
                // Другой метод
            }
        }
        return best;
    }

    private static String pretty(String key) {
        String[] parts = key.split(":", 2);
        String path = parts.length > 1 ? parts[1] : parts[0];
        String namespace = parts.length > 1 ? parts[0] : "minecraft";
        StringBuilder out = new StringBuilder();
        for (String word : path.split("[_.\\-]+")) {
            if (word.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        if (out.length() == 0) {
            out.append(key);
        }
        if (!"minecraft".equals(namespace)) {
            out.append(" [").append(namespace).append(']');
        }
        return out.toString();
    }

    /** Результат поиска: координаты и строка ответа ванильной команды. */
    public record Result(int x, int y, int z, String rawMessage) {
    }

    /** Выполняет ванильный /locate от имени перехватывающего CommandSender. */
    public Result locate(String kind, String key) {
        List<String> captured = new ArrayList<>();
        try (ConsoleCapture capture = ConsoleCapture.start()) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "locate " + kind + " " + key);
            captured.addAll(capture.lines());
        } catch (Throwable ex) {
            ConsoleReporter.error(plugin, "[locate] Ошибка выполнения /locate " + kind + " " + key
                    + ": " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return null;
        }
        String output = captured.stream()
                .filter(line -> line.toLowerCase(Locale.ROOT).contains("found")
                        || COORDS.matcher(line).find())
                .reduce((a, b) -> a + " | " + b)
                .orElse(String.join(" | ", captured));
        Matcher matcher = COORDS.matcher(output);
        if (!matcher.find()) {
            ConsoleReporter.warn(plugin, "[locate] Не удалось получить координаты для " + kind + " " + key
                    + " (ответ: " + (output.isEmpty() ? "<пусто>" : output) + ")");
            return null;
        }
        int x = Integer.parseInt(matcher.group(1));
        int y = parseY(matcher.group(2));
        int z = Integer.parseInt(matcher.group(3));
        ConsoleReporter.success(plugin, "[locate] " + kind + " " + key + " -> [" + x + ", " + y + ", " + z + "]");
        return new Result(x, y, z, output);
    }

    /** В /locate координата Y может быть '~', '~64' или числом. */
    private static int parseY(String raw) {
        String text = raw.trim().replace("~", "");
        if (text.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /**
     * Отправляет клиенту Xaero служебное сообщение shared waypoint.
     * Xaero's Minimap/World Map распознаёт формат xaero-waypoint:... и предлагает
     * добавить точку на карту. Обычным результатом команды это сообщение не является.
     */
    public void sendXaeroWaypoint(Player player, String name, Result result) {
        String dim = dimensionToken(player.getWorld());
        String cleanName = name.replace(":", " ").replace(";", " ").trim();
        if (cleanName.isEmpty()) {
            cleanName = "Point";
        }
        String message = "xaero-waypoint:" + cleanName + ":*:" + result.x() + ":" + result.y() + ":"
                + result.z() + ":6:0:0:" + dim;
        player.sendMessage(message);
        ConsoleReporter.info(plugin, "[Xaero] Отправлена точка '" + cleanName + "' ["
                + result.x() + ", " + result.y() + ", " + result.z() + "] игроку " + player.getName());
    }

    private static String dimensionToken(World world) {
        switch (world.getEnvironment()) {
            case NETHER:
                return "the-nether-waypoints";
            case THE_END:
                return "the-end-waypoints";
            default:
                break;
        }
        String key;
        try {
            Method getKey = world.getClass().getMethod("getKey");
            Object namespacedKey = getKey.invoke(world);
            key = namespacedKey == null ? null : namespacedKey.toString();
        } catch (Throwable ignored) {
            key = null;
        }
        if (key == null || key.startsWith("minecraft:overworld")) {
            return "overworld-waypoints";
        }
        // Формат Xaero для кастомных измерений: dim$namespace$path(c / %)-waypoints
        return "dim$" + key.replace(":", "$").replace("/", "%") + "-waypoints";
    }

    /** Консольный вариант: /alocate <biome|structure> <ключ> [ник]. */
    public void locateFromConsole(String kind, String key, String targetName) {
        Result result = locate(kind, key);
        if (result == null) {
            ConsoleReporter.error(plugin, "[locate] Точка не найдена: " + kind + " " + key);
            return;
        }
        if (targetName != null) {
            Player target = Bukkit.getPlayerExact(targetName);
            if (target != null) {
                sendXaeroWaypoint(target, pretty(key), result);
            } else {
                ConsoleReporter.error(plugin, "[locate] Игрок не в сети: " + targetName);
            }
        }
    }
}

package ru.funduk.administer;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Хранит состояние vanish / infinite food между перезапусками сервера.
 * Для оффлайн-игроков дополнительно запоминаются ники (чтобы при входе
 * состояние применилось даже при несовпадении offline/online UUID).
 */
public final class StateStore {

    private final Plugin plugin;
    private final File file;
    private final Set<UUID> vanished = new HashSet<>();
    private final Set<String> vanishedNames = new HashSet<>();
    private final Map<UUID, String> previousGameModes = new HashMap<>();
    private final Map<UUID, Boolean> previousInvulnerable = new HashMap<>();
    private final Set<UUID> infiniteFood = new HashSet<>();

    public StateStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "data.yml");
    }

    public void load() {
        vanished.clear();
        vanishedNames.clear();
        previousGameModes.clear();
        previousInvulnerable.clear();
        infiniteFood.clear();

        if (!file.exists()) {
            return;
        }
        try {
            YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
            readUuidList(config, "vanished", vanished);
            for (String name : config.getStringList("vanished-names")) {
                if (!name.isEmpty()) {
                    vanishedNames.add(name.toLowerCase(Locale.ROOT));
                }
            }
            readUuidList(config, "infinite-food", infiniteFood);

            ConfigurationSection modes = config.getConfigurationSection("previous-gamemodes");
            if (modes != null) {
                for (String key : modes.getKeys(false)) {
                    try {
                        previousGameModes.put(UUID.fromString(key), modes.getString(key, "SURVIVAL"));
                    } catch (IllegalArgumentException ignored) {
                        // Битая запись — игнорируем
                    }
                }
            }
            ConfigurationSection invuln = config.getConfigurationSection("previous-invulnerable");
            if (invuln != null) {
                for (String key : invuln.getKeys(false)) {
                    try {
                        previousInvulnerable.put(UUID.fromString(key), invuln.getBoolean(key, false));
                    } catch (IllegalArgumentException ignored) {
                        // Битая запись — игнорируем
                    }
                }
            }
        } catch (Exception ex) {
            plugin.getLogger().log(Level.WARNING, "Не удалось загрузить data.yml", ex);
        }
    }

    public void save() {
        try {
            if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
                plugin.getLogger().warning("Не удалось создать папку плагина");
            }
            YamlConfiguration config = new YamlConfiguration();
            config.set("vanished", toStringList(vanished));
            config.set("vanished-names", new ArrayList<>(vanishedNames));
            config.set("infinite-food", toStringList(infiniteFood));

            ConfigurationSection modes = config.createSection("previous-gamemodes");
            previousGameModes.forEach((uuid, mode) -> modes.set(uuid.toString(), mode));
            ConfigurationSection invuln = config.createSection("previous-invulnerable");
            previousInvulnerable.forEach((uuid, value) -> invuln.set(uuid.toString(), value));

            config.save(file);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Не удалось сохранить data.yml", ex);
        }
    }

    public Set<UUID> getVanished() {
        return vanished;
    }

    public Set<String> getVanishedNames() {
        return vanishedNames;
    }

    public Map<UUID, String> getPreviousGameModes() {
        return previousGameModes;
    }

    public Map<UUID, Boolean> getPreviousInvulnerable() {
        return previousInvulnerable;
    }

    public Set<UUID> getInfiniteFood() {
        return infiniteFood;
    }

    /** Проверяет, должен ли игрок при входе сразу оказаться в vanish. */
    public boolean shouldVanishOnJoin(Player player) {
        String name = player.getName().toLowerCase(Locale.ROOT);
        String uuid = player.getUniqueId().toString();

        if (vanished.contains(player.getUniqueId()) || vanishedNames.contains(name)) {
            return true;
        }
        if (plugin.getConfig().getBoolean("vanish-all-on-join", false)) {
            return true;
        }
        List<String> auto = plugin.getConfig().getStringList("auto-vanish-players");
        for (String entry : auto) {
            String normalized = entry.toLowerCase(Locale.ROOT);
            if (normalized.equals(name) || normalized.equals(uuid)) {
                return true;
            }
        }
        return false;
    }

    private static void readUuidList(YamlConfiguration config, String path, Collection<UUID> out) {
        for (String entry : config.getStringList(path)) {
            try {
                out.add(UUID.fromString(entry));
            } catch (IllegalArgumentException ignored) {
                // Битая запись — игнорируем
            }
        }
    }

    private static List<String> toStringList(Collection<UUID> uuids) {
        List<String> result = new ArrayList<>(uuids.size());
        for (UUID uuid : uuids) {
            result.add(uuid.toString());
        }
        return result;
    }
}

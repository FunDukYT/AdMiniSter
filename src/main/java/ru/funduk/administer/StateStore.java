package ru.funduk.administer;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Хранит состояние vanish / infinite food между перезапусками сервера.
 */
public final class StateStore {

    private final Plugin plugin;
    private final File file;
    private final Set<UUID> vanished = new HashSet<>();
    private final Map<UUID, String> previousGameModes = new HashMap<>();
    private final Map<UUID, Boolean> previousInvulnerable = new HashMap<>();
    private final Set<UUID> infiniteFood = new HashSet<>();

    public StateStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "data.yml");
    }

    public void load() {
        vanished.clear();
        previousGameModes.clear();
        previousInvulnerable.clear();
        infiniteFood.clear();

        if (!file.exists()) {
            return;
        }
        try {
            YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
            readUuidList(config, "vanished", vanished);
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

    public Map<UUID, String> getPreviousGameModes() {
        return previousGameModes;
    }

    public Map<UUID, Boolean> getPreviousInvulnerable() {
        return previousInvulnerable;
    }

    public Set<UUID> getInfiniteFood() {
        return infiniteFood;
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

    private static java.util.List<String> toStringList(Collection<UUID> uuids) {
        java.util.List<String> result = new java.util.ArrayList<>(uuids.size());
        for (UUID uuid : uuids) {
            result.add(uuid.toString());
        }
        return result;
    }
}

package ru.funduk.administer;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/**
 * Абсолютное скрытие игрока:
 *  - убирается из таба (hidePlayer + страховка PlayerInfoRemove);
 *  - скрывается из мира для всех игроков (hidePlayer);
 *  - переводится в режим наблюдателя (SPECTATOR), прежний режим запоминается;
 *  - сообщения входа/выхода/смерти подавляются;
 *  - чат, урон и агрессия мобов блокируются;
 *  - состояние сохраняется между перезапусками.
 */
public final class VanishManager {

    private final Plugin plugin;
    private final StateStore state;
    private final TabHideHelper tabHider;

    public VanishManager(Plugin plugin, StateStore state, TabHideHelper tabHider) {
        this.plugin = plugin;
        this.state = state;
        this.tabHider = tabHider;
    }

    public boolean isVanished(UUID uuid) {
        return state.getVanished().contains(uuid);
    }

    public boolean isVanished(Player player) {
        return isVanished(player.getUniqueId());
    }

    public int vanishedCount() {
        return state.getVanished().size();
    }

    public void toggle(Player target, String initiator) {
        if (isVanished(target)) {
            unvanish(target, initiator);
        } else {
            vanish(target, initiator);
        }
    }

    public void vanish(Player target, String initiator) {
        if (isVanished(target)) {
            ConsoleReporter.info(plugin, "[vanish] " + target.getName() + " уже скрыт (инициатор: " + initiator + ")");
            return;
        }
        UUID uuid = target.getUniqueId();
        GameMode previousMode = target.getGameMode();
        state.getPreviousGameModes().put(uuid,
                previousMode == GameMode.SPECTATOR ? GameMode.SURVIVAL.name() : previousMode.name());
        state.getPreviousInvulnerable().put(uuid, target.isInvulnerable());
        state.getVanished().add(uuid);

        applyToOnline(target);
        setVanishedMetadata(target, true);

        target.setGameMode(GameMode.SPECTATOR);
        target.setInvulnerable(true);

        state.save();
        ConsoleReporter.success(plugin, "[vanish] Игрок " + target.getName() + " скрыт; режим наблюдателя включён (инициатор: " + initiator + ")");
    }

    public void unvanish(Player target, String initiator) {
        if (!isVanished(target)) {
            ConsoleReporter.info(plugin, "[vanish] " + target.getName() + " не был скрыт (инициатор: " + initiator + ")");
            return;
        }
        UUID uuid = target.getUniqueId();
        state.getVanished().remove(uuid);

        String modeName = state.getPreviousGameModes().remove(uuid);
        GameMode previousMode = safeMode(modeName);
        boolean previousInvulnerable = Boolean.TRUE.equals(state.getPreviousInvulnerable().remove(uuid));

        target.setGameMode(previousMode);
        target.setInvulnerable(previousInvulnerable);
        setVanishedMetadata(target, false);

        for (Player observer : Bukkit.getOnlinePlayers()) {
            if (observer.getUniqueId().equals(uuid)) {
                continue;
            }
            observer.showPlayer(plugin, target);
        }

        state.save();
        ConsoleReporter.success(plugin, "[vanish] Игрок " + target.getName() + " снова видим; режим: " + previousMode + " (инициатор: " + initiator + ")");
    }

    /** Повторно применяет скрытие ко всем игрокам (после загрузки/перезагрузки). */
    public void resyncAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isVanished(player)) {
                applyToOnline(player);
            } else {
                for (UUID vanishedUuid : state.getVanished()) {
                    Player vanished = Bukkit.getPlayer(vanishedUuid);
                    if (vanished != null) {
                        player.hidePlayer(plugin, vanished);
                        tabHider.removeFromTab(player, vanishedUuid);
                    }
                }
            }
        }
    }

    /** Вызывается при входе игрока: скрывает его от всех и прячет от него других скрытых. */
    public void onJoin(Player player) {
        UUID uuid = player.getUniqueId();
        if (isVanished(player)) {
            String modeName = state.getPreviousGameModes().get(uuid);
            if (modeName == null) {
                GameMode current = player.getGameMode();
                state.getPreviousGameModes().put(uuid,
                        current == GameMode.SPECTATOR ? GameMode.SURVIVAL.name() : current.name());
            }
            state.getPreviousInvulnerable().putIfAbsent(uuid, player.isInvulnerable());
            applyToOnline(player);
            setVanishedMetadata(player, true);
            player.setGameMode(GameMode.SPECTATOR);
            player.setInvulnerable(true);
        } else {
            for (UUID vanishedUuid : state.getVanished()) {
                Player vanished = Bukkit.getPlayer(vanishedUuid);
                if (vanished != null) {
                    player.hidePlayer(plugin, vanished);
                    tabHider.removeFromTab(player, vanishedUuid);
                }
            }
        }
    }

    private void applyToOnline(Player target) {
        UUID uuid = target.getUniqueId();
        for (Player observer : Bukkit.getOnlinePlayers()) {
            if (observer.getUniqueId().equals(uuid)) {
                continue;
            }
            observer.hidePlayer(plugin, target);
            tabHider.removeFromTab(observer, uuid);
        }
    }

    /**
     * Стандартный флаг "vanished" в метаданных игрока.
     * Это позволяет TAB, Essentials, CMI и другим плагинам корректно определять
     * скрытого игрока (TAB исключает его из %online% и Layout, не показывая полупрозрачным курсивом).
     */
    private void setVanishedMetadata(Player player, boolean vanished) {
        if (vanished) {
            player.setMetadata("vanished", new FixedMetadataValue(plugin, true));
        } else {
            player.removeMetadata("vanished", plugin);
        }
    }

    private static GameMode safeMode(String name) {
        try {
            return name == null ? GameMode.SURVIVAL : GameMode.valueOf(name);
        } catch (IllegalArgumentException ex) {
            return GameMode.SURVIVAL;
        }
    }
}

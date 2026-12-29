package ru.funduk.administer;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.UUID;

/**
 * Абсолютное скрытие игрока:
 *  - убирается из таба (hidePlayer + PlayerInfoRemove + периодическая очистка);
 *  - скрывается из мира для всех игроков (hidePlayer);
 *  - переводится в режим наблюдателя (SPECTATOR), прежний режим запоминается;
 *  - выставляется флаг "vanished" в метаданных (совместимость с TAB/Essentials/CMI);
 *  - сообщения входа/выхода/смерти подавляются, чат, урон и агрессия мобов блокируются;
 *  - состояние сохраняется в data.yml, в т.ч. для оффлайн-игроков и входа сразу в vanish.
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
        return state.getVanished().size() + state.getVanishedNames().size();
    }

    public void toggle(Player target, String initiator) {
        if (isVanished(target)) {
            unvanish(target, initiator);
        } else {
            vanish(target, initiator);
        }
    }

    /** Переключает vanish для игрока, в сети он или нет. */
    public void toggleOffline(OfflinePlayer target, String initiator) {
        if (target.isOnline() && target.getPlayer() != null) {
            toggle(target.getPlayer(), initiator);
            return;
        }
        String name = target.getName();
        if (name == null || name.isEmpty()) {
            ConsoleReporter.error(plugin, "[vanish] Не удалось определить ник игрока");
            return;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        UUID uuid = target.getUniqueId();
        if (state.getVanished().contains(uuid) || state.getVanishedNames().contains(lower)) {
            state.getVanished().remove(uuid);
            state.getVanishedNames().remove(lower);
            state.save();
            ConsoleReporter.success(plugin, "[vanish] Игрок " + name
                    + " (offline) больше не будет скрыт при входе (инициатор: " + initiator + ")");
        } else {
            state.getVanished().add(uuid);
            state.getVanishedNames().add(lower);
            state.save();
            ConsoleReporter.success(plugin, "[vanish] Игрок " + name
                    + " (offline) будет сразу скрыт при входе (инициатор: " + initiator + ")");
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
        state.getVanishedNames().remove(target.getName().toLowerCase(Locale.ROOT));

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
        state.getVanishedNames().remove(target.getName().toLowerCase(Locale.ROOT));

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
                setVanishedMetadata(player, true);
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

    /** Вызывается при входе игрока: при необходимости сразу уводит в vanish и скрывает от всех. */
    public void onJoin(Player player) {
        UUID uuid = player.getUniqueId();
        String lower = player.getName().toLowerCase(Locale.ROOT);
        boolean shouldVanish = state.shouldVanishOnJoin(player);

        if (shouldVanish) {
            state.getVanishedNames().remove(lower);
            boolean already = state.getVanished().add(uuid);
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
            state.save();
            if (!already) {
                ConsoleReporter.success(plugin, "[vanish] Игрок " + player.getName() + " вошёл сразу в vanish");
            }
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

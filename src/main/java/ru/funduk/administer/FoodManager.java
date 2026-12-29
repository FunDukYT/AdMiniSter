package ru.funduk.administer;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/**
 * Управление голодом: установка уровня 0..20 или режим infinite (голод не расходуется).
 * Явная установка количества голода отключает режим infinite.
 */
public final class FoodManager {

    private final Plugin plugin;
    private final StateStore state;

    public FoodManager(Plugin plugin, StateStore state) {
        this.plugin = plugin;
        this.state = state;
    }

    public boolean isInfinite(UUID uuid) {
        return state.getInfiniteFood().contains(uuid);
    }

    public int infiniteCount() {
        return state.getInfiniteFood().size();
    }

    public void feed(Player target, int amount, boolean infinite, String initiator) {
        if (infinite) {
            state.getInfiniteFood().add(target.getUniqueId());
            refill(target);
            state.save();
            ConsoleReporter.success(plugin, "[feed] Игрок " + target.getName()
                    + ": включён бесконечный голод (инициатор: " + initiator + ")");
            return;
        }
        if (amount < 0 || amount > 20) {
            ConsoleReporter.error(plugin, "[feed] Количество голода должно быть от 0 до 20 (получено: " + amount + ")");
            return;
        }
        state.getInfiniteFood().remove(target.getUniqueId());
        target.setFoodLevel(amount);
        target.setSaturation(Math.min(20F, amount / 2F));
        target.setExhaustion(0F);
        state.save();
        ConsoleReporter.success(plugin, "[feed] Игрок " + target.getName()
                + ": голод установлен на " + amount + ", бесконечный режим отключён (инициатор: " + initiator + ")");
    }

    public void onJoin(Player player) {
        if (isInfinite(player.getUniqueId())) {
            refill(player);
        }
    }

    /** Поддерживает полный голод и нулевую усталость у игроков с бесконечным голодом. */
    public void tick() {
        for (UUID uuid : state.getInfiniteFood()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                refill(player);
            }
        }
    }

    private static void refill(Player player) {
        player.setFoodLevel(20);
        player.setSaturation(20F);
        player.setExhaustion(0F);
    }
}

package ru.funduk.administer;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Управление здоровьем игрока (в полусердечках — внутренняя единица Bukkit/Minecraft).
 * Поддерживает увеличенный максимум здоровья, заданный модами или атрибутами.
 */
public final class HealthManager {

    private final Plugin plugin;

    public HealthManager(Plugin plugin) {
        this.plugin = plugin;
    }

    public void heal(Player target, Double requested, String initiator) {
        if (target.isDead()) {
            ConsoleReporter.error(plugin, "[heal] Игрок " + target.getName() + " мёртв — здоровье изменить нельзя");
            return;
        }
        double max = target.getMaxHealth();
        double amount = requested == null ? max : requested;
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0) {
            ConsoleReporter.error(plugin, "[heal] Некорректное количество здоровья: " + requested);
            return;
        }
        if (amount > max) {
            ConsoleReporter.warn(plugin, "[heal] Запрошено " + amount + ", ограничено максимумом " + max);
            amount = max;
        }
        target.setHealth(amount);
        ConsoleReporter.success(plugin, "[heal] Игрок " + target.getName()
                + ": здоровье установлено на " + format(amount) + " / " + format(max)
                + " (инициатор: " + initiator + ")");
    }

    private static String format(double value) {
        return value == (long) value ? String.valueOf((long) value) : String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}

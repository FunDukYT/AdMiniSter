package ru.funduk.administer;

import org.bukkit.plugin.Plugin;

/**
 * Все результаты выполнения команд выводятся ИСКЛЮЧИТЕЛЬНО в консоль сервера.
 * Игрокам в чат не отправляется ничего.
 */
public final class ConsoleReporter {

    private ConsoleReporter() {
    }

    public static void info(Plugin plugin, String message) {
        plugin.getLogger().info(message);
    }

    public static void warn(Plugin plugin, String message) {
        plugin.getLogger().warning(message);
    }

    public static void success(Plugin plugin, String message) {
        plugin.getLogger().info("[OK] " + message);
    }

    public static void error(Plugin plugin, String message) {
        plugin.getLogger().warning("[ОШИБКА] " + message);
    }

    public static String senderName(org.bukkit.command.CommandSender sender) {
        return sender instanceof org.bukkit.command.ConsoleCommandSender ? "CONSOLE" : sender.getName();
    }
}

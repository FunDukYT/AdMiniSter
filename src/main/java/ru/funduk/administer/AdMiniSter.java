package ru.funduk.administer;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import ru.funduk.administer.enchant.EnchantGui;
import ru.funduk.administer.enchant.EnchantService;
import ru.funduk.administer.enchant.NbtItemAccess;
import ru.funduk.administer.gui.AdminGui;
import ru.funduk.administer.gui.LocateGui;
import ru.funduk.administer.locate.LocateService;

import java.util.Set;
import java.util.UUID;

/**
 * AdMiniSter — админ-инструменты для Minecraft 1.20.1 (Bukkit / Spigot / Paper / Mohist).
 * Использует только Bukkit API; доступ к NMS для произвольных зачарований — через
 * рефлексию с откатом на Bukkit API.
 */
public final class AdMiniSter extends JavaPlugin implements Listener {

    private StateStore state;
    private TabHideHelper tabHider;
    private VanishManager vanish;
    private FoodManager food;
    private HealthManager health;
    private EnchantService enchantService;
    private EnchantGui gui;
    private LocateService locateService;
    private LocateGui locateGui;
    private AdminGui adminGui;
    private CommandHandler commands;
    private int foodTaskId = -1;
    private int tabTaskId = -1;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        state = new StateStore(this);
        state.load();
        tabHider = new TabHideHelper();
        vanish = new VanishManager(this, state, tabHider);
        food = new FoodManager(this, state);
        health = new HealthManager(this);
        enchantService = new EnchantService(new NbtItemAccess());
        gui = new EnchantGui(this, enchantService);
        locateService = new LocateService(this);
        locateGui = new LocateGui(this, locateService, player -> adminGui.open(player));
        adminGui = new AdminGui(this, vanish, food, health, gui, locateGui, locateService, this::reload);
        commands = new CommandHandler(this, vanish, food, health, enchantService, gui,
                adminGui, locateGui, locateService);

        register("vanish", commands, commands);
        register("feed", commands, commands);
        register("heal", commands, commands);
        register("enchant", commands, commands);
        register("administer", commands, commands);
        register("alocate", commands, commands);

        Bukkit.getPluginManager().registerEvents(this, this);
        vanish.resyncAll();
        foodTaskId = Bukkit.getScheduler().runTaskTimer(this, food::tick, 20L, 10L).getTaskId();
        // Страховка от плагинов, перерисовывающих таб (TAB, Layout и т.п.):
        // повторно убираем скрытых игроков из tab list каждую секунду.
        tabTaskId = Bukkit.getScheduler().runTaskTimer(this, this::resendTabRemoval, 20L, 20L).getTaskId();

        ConsoleReporter.success(this, "AdMiniSter v" + getDescription().getVersion() + " включён"
                + " | NBT: " + (enchantService.getNbt().isAvailable() ? "да" : "нет (Bukkit fallback)")
                + " | зачарований: " + enchantService.getCatalog().size());
        if (!enchantService.getNbt().isAvailable()) {
            ConsoleReporter.warn(this, "NBT-доступ недоступен: " + enchantService.getNbt().getError());
        }
    }

    @Override
    public void onDisable() {
        if (foodTaskId != -1) {
            Bukkit.getScheduler().cancelTask(foodTaskId);
            foodTaskId = -1;
        }
        if (tabTaskId != -1) {
            Bukkit.getScheduler().cancelTask(tabTaskId);
            tabTaskId = -1;
        }
        if (gui != null) {
            gui.closeAll();
        }
        if (adminGui != null) {
            adminGui.closeAll();
        }
        if (locateGui != null) {
            locateGui.closeAll();
        }
        if (state != null) {
            state.save();
        }
        ConsoleReporter.info(this, "AdMiniSter выключен");
    }

    private void register(String name, org.bukkit.command.CommandExecutor executor,
                          org.bukkit.command.TabCompleter completer) {
        var command = getCommand(name);
        if (command == null) {
            ConsoleReporter.error(this, "Команда /" + name + " не объявлена в plugin.yml");
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(completer);
    }

    public StateStore getState() {
        return state;
    }

    public TabHideHelper getTabHider() {
        return tabHider;
    }

    public EnchantService getEnchantService() {
        return enchantService;
    }

    public void reload() {
        reloadConfig();
        state.load();
        enchantService.refreshCatalog();
        locateService.refreshCatalog();
        vanish.resyncAll();
        ConsoleReporter.success(this, "[reload] Конфиг и состояние загружены, каталоги обновлены"
                + " (зачарований: " + enchantService.getCatalog().size()
                + ", биомов: " + locateService.getBiomes().size()
                + ", структур: " + locateService.getStructures().size() + ")");
    }

    private void resendTabRemoval() {
        Set<UUID> vanished = state.getVanished();
        if (vanished.isEmpty()) {
            return;
        }
        for (UUID uuid : vanished) {
            for (Player observer : Bukkit.getOnlinePlayers()) {
                if (!observer.getUniqueId().equals(uuid)) {
                    tabHider.removeFromTab(observer, uuid);
                }
            }
        }
    }

    // === Слушатели событий ===

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        vanish.onJoin(player);
        food.onJoin(player);
        if (vanish.isVanished(player)) {
            event.setJoinMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        if (vanish.isVanished(event.getPlayer())) {
            event.setQuitMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        // Скрытый игрок не должен светить в чате; исключение — диалог ввода GUI.
        if (vanish.isVanished(player) && !gui.isGuiOpen(player)
                && !adminGui.isOpen(player) && !locateGui.isOpen(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFoodChange(FoodLevelChangeEvent event) {
        Entity entity = event.getEntity();
        if (entity instanceof Player player && food.isInfinite(player.getUniqueId())) {
            event.setCancelled(true);
            player.setFoodLevel(20);
            player.setSaturation(20F);
            player.setExhaustion(0F);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && vanish.isVanished(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMobTarget(EntityTargetLivingEntityEvent event) {
        LivingEntity target = event.getTarget();
        if (target instanceof Player player && vanish.isVanished(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        if (vanish.isVanished(event.getEntity())) {
            event.setDeathMessage(null);
        }
    }

    // При vanish себя игрок переходит в SPECTATOR, и некоторые ядра отменяют клики
    // spectators до наших обработчиков — поэтому ignoreCancelled=false.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onGuiClick(InventoryClickEvent event) {
        Object holder = event.getInventory().getHolder();
        if (holder instanceof EnchantGui.Holder) {
            gui.onClick(event);
        } else if (holder instanceof AdminGui.Holder) {
            adminGui.onClick(event);
        } else if (holder instanceof LocateGui.Holder) {
            locateGui.onClick(event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onGuiClose(InventoryCloseEvent event) {
        gui.onClose(event);
        adminGui.onClose(event);
        locateGui.onClose(event);
    }
}

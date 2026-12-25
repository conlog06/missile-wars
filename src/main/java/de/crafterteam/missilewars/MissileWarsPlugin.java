package de.crafterteam.missilewars;

import de.crafterteam.missilewars.game.GameItems;
import de.crafterteam.missilewars.game.GameListener;
import de.crafterteam.missilewars.game.GameManager;
import de.crafterteam.missilewars.game.JoinSigns;
import de.crafterteam.missilewars.game.MissilePreview;
import de.crafterteam.missilewars.stats.LeaderboardHolograms;
import de.crafterteam.missilewars.stats.StatsManager;
import de.crafterteam.missilewars.map.MapManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.List;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

public final class MissileWarsPlugin extends JavaPlugin {

    private MapManager maps;
    private GameManager games;
    private GameItems items;
    private GameListener listener;
    private StatsManager stats;
    private de.crafterteam.missilewars.network.LobbyBridge lobbyBridge;
    private de.crafterteam.missilewars.network.ProxyBridge proxyBridge;
    private JoinSigns signs;
    private MissilePreview preview;
    private LeaderboardHolograms holograms;
    private de.crafterteam.missilewars.map.WaitingLobby waitingLobby;
    private de.crafterteam.missilewars.network.ServerMode serverMode;
    private de.crafterteam.missilewars.rank.NameTags nameTags;
    private de.crafterteam.missilewars.shop.Shop shop;
    private de.crafterteam.missilewars.stats.Progression progression;
    private de.crafterteam.missilewars.staff.StaffMode staff;
    private de.crafterteam.missilewars.stats.Season season;
    private de.crafterteam.missilewars.missile.CustomMissiles customMissiles;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // gemeinsamer Server: MySQL-Zugangsdaten aus der Turnier-Config übernehmen (stehen dann nur an einer Stelle)
        if (de.crafterteam.missilewars.util.TurnierHook.mysql(getConfig(), "storage.mysql")) getConfig().set("storage.type", "mysql");
        de.crafterteam.missilewars.util.TurnierHook.mysql(getConfig(), "lobbysystem.mysql");
        // Migration alter Configs (vor 2.1): Item-Intervall auf 20 s
        int cfgVersion = getConfig().isSet("config-version") ? getConfig().getInt("config-version") : 2;
        if (cfgVersion < 3) {
            getConfig().set("item-interval", 20);
            getLogger().info("Config migriert: item-interval = 20 s, Einzelspiel-Modus aktiv.");
        }
        if (cfgVersion < 4) {
            getConfig().set("portal.loss-percent", 25);
            getConfig().set("config-version", 4);
            getLogger().info("Config migriert: Portal-HP-Modus (25 %) für Fortschritt im Scoreboard.");
        }
        if (cfgVersion < 7) {
            // 2.5: Start nur per Bereit (AFK-Check 60 s), teurere Runden-Shop-Preise
            getConfig().set("ready.required-up-to", 100);
            getConfig().set("afk-seconds", 60);
            org.bukkit.configuration.ConfigurationSection shop = getConfig().getConfigurationSection("shop.round-items");
            if (shop != null) for (String k : shop.getKeys(false)) shop.set(k, (int) Math.round(shop.getInt(k) * 1.5));
            getConfig().set("config-version", 7);
            getLogger().info("Config migriert: Start nur per Bereit, AFK 60 s, Runden-Shop-Preise x1,5.");
        }
        if (cfgVersion < 8) {
            // 2.6: mehrere Lobbys, Start-Timer erst ab 4 Spielern, AFK nur als Hinweis nach 5 Minuten
            getConfig().set("afk-seconds", 300);
            getConfig().set("afk-action", "message");
            getConfig().set("countdown.normal", 60);
            getConfig().set("countdown.auto-from", 4);
            getConfig().set("queues.max-games", 2);
            getConfig().set("ready.required-up-to", null);
            getConfig().set("ready.timeout", null);
            getConfig().set("ready.timeout-action", null);
            getConfig().set("config-version", 8);
            getLogger().info("Config migriert: 2 Lobbys, Timer ab 4 Spielern (60 s), AFK-Hinweis nach 5 min.");
        }
        getConfig().options().copyDefaults(true);   // neue Optionen in alte config.yml übernehmen
        // neue Kurzbefehle in bestehende Listen aufnehmen (copyDefaults ergänzt keine Listen)
        List<String> sc = new java.util.ArrayList<>(getConfig().getStringList("shortcuts.commands"));
        boolean scChanged = false;
        for (String add : List.of("privat", "editor", "saison")) {
            if (!sc.isEmpty() && !sc.contains(add)) {
                sc.add(add);
                scChanged = true;
            }
        }
        if (scChanged) getConfig().set("shortcuts.commands", sc);
        saveConfig();
        maps = new MapManager(this);
        games = new GameManager(this);
        items = new GameItems(this);
        stats = new StatsManager(this);
        lobbyBridge = new de.crafterteam.missilewars.network.LobbyBridge(this);
        lobbyBridge.start();
        proxyBridge = new de.crafterteam.missilewars.network.ProxyBridge(this);
        proxyBridge.start();
        signs = new JoinSigns(this);
        preview = new MissilePreview(this);
        holograms = new LeaderboardHolograms(this);
        waitingLobby = new de.crafterteam.missilewars.map.WaitingLobby(this);
        serverMode = new de.crafterteam.missilewars.network.ServerMode(this);
        nameTags = new de.crafterteam.missilewars.rank.NameTags(this);
        shop = new de.crafterteam.missilewars.shop.Shop(this);
        progression = new de.crafterteam.missilewars.stats.Progression(this);
        staff = new de.crafterteam.missilewars.staff.StaffMode(this);
        season = new de.crafterteam.missilewars.stats.Season(this);
        customMissiles = new de.crafterteam.missilewars.missile.CustomMissiles(this);
        getServer().getPluginManager().registerEvents(customMissiles, this);
        getServer().getPluginManager().registerEvents(staff, this);
        maps.load();
        stats.load();
        signs.load();
        signs.start();
        holograms.load();
        holograms.start();
        games.cleanupLeftovers();
        waitingLobby.init();
        serverMode.init();
        nameTags.init();
        getServer().getPluginManager().registerEvents(serverMode, this);
        getServer().getPluginManager().registerEvents(nameTags, this);
        // Stats regelmäßig sichern
        Bukkit.getScheduler().runTaskTimer(this, stats::save, 20L * 300, 20L * 300);
        // MySQL: Ranglisten alle 5 min mit Werten anderer Server abgleichen; Stats beim Join frisch laden
        Bukkit.getScheduler().runTaskTimer(this, stats::refreshAll, 20L * 310, 20L * 300);
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
            public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
                stats.refreshPlayer(e.getPlayer());
                lobbyBridge.onJoin(e.getPlayer());
                // Saisonwechsel abrechnen, nachdem die (MySQL-)Stats frisch geladen sind
                org.bukkit.entity.Player jp = e.getPlayer();
                Bukkit.getScheduler().runTaskLater(MissileWarsPlugin.this, () -> {
                    if (jp.isOnline()) season.check(jp);
                }, 60L);
            }

            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
                stats.save();
                lobbyBridge.onQuit(e.getPlayer());
                proxyBridge.forget(e.getPlayer().getUniqueId());
            }
        }, this);

        listener = new GameListener(this);
        getServer().getPluginManager().registerEvents(listener, this);

        // Modernes Paper-Command-System (Brigadier, Lifecycle) statt plugin.yml
        MwCommand cmd = new MwCommand(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
        {
            event.registrar().register("mw", "Missile Wars", List.of("missilewars", "missiles"), cmd);
            // Kurzbefehle ohne /mw (in der config unter shortcuts abschaltbar/erweiterbar)
            if (getConfig().getBoolean("shortcuts.enabled", true) && !de.crafterteam.missilewars.util.TurnierHook.shared()) {
                for (String s : getConfig().getStringList("shortcuts.commands")) {
                    String name = s.toLowerCase(Locale.ROOT).trim();
                    if (name.isEmpty() || name.equals("mw")) continue;
                    try {
                        event.registrar().register(name, "Missile Wars: /mw " + name, cmd.shortcut(name));
                    } catch (RuntimeException ex) {
                        getLogger().warning("Kurzbefehl /" + name + " konnte nicht registriert werden: " + ex.getMessage());
                    }
                }
            }
        });
        Bukkit.getScheduler().runTaskLater(this, () -> games.ensureOpenLobby(), 60L);   // erste Lobby vorbereiten
        // PlaceholderAPI (optional)
        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            try {
                new de.crafterteam.missilewars.hook.MissileWarsPlaceholders(this).register();
                getLogger().info("PlaceholderAPI erkannt – %mw_...% Platzhalter aktiv.");
            } catch (Throwable t) {
                getLogger().warning("PlaceholderAPI-Hook fehlgeschlagen: " + t.getMessage());
            }
        }
        getLogger().info("MissileWars aktiv – " + maps.all().size() + " Map(s).");
    }

    @Override
    public void onDisable() {
        if (staff != null) staff.disableAll();
        if (customMissiles != null) customMissiles.exitAll();
        if (games != null) games.shutdownAll();
        if (preview != null) preview.hideAll();
        if (holograms != null) holograms.despawnAll();
        if (waitingLobby != null) waitingLobby.shutdown();
        if (stats != null) stats.shutdown();
        if (lobbyBridge != null) lobbyBridge.stop();
    }

    public StatsManager stats() { return stats; }
    public de.crafterteam.missilewars.network.LobbyBridge lobbyBridge() { return lobbyBridge; }
    public de.crafterteam.missilewars.network.ProxyBridge proxyBridge() { return proxyBridge; }
    public JoinSigns signs() { return signs; }
    public MissilePreview preview() { return preview; }
    public LeaderboardHolograms holograms() { return holograms; }
    public de.crafterteam.missilewars.map.WaitingLobby waitingLobby() { return waitingLobby; }
    public de.crafterteam.missilewars.network.ServerMode serverMode() { return serverMode; }
    public de.crafterteam.missilewars.rank.NameTags nameTags() { return nameTags; }
    public de.crafterteam.missilewars.shop.Shop shop() { return shop; }
    public de.crafterteam.missilewars.stats.Progression progression() { return progression; }
    public de.crafterteam.missilewars.staff.StaffMode staff() { return staff; }
    public de.crafterteam.missilewars.stats.Season season() { return season; }
    public de.crafterteam.missilewars.missile.CustomMissiles customMissiles() { return customMissiles; }
    public MapManager maps() { return maps; }
    public GameManager games() { return games; }
    public GameItems items() { return items; }

    public void reloadAll() {
        reloadConfig();
        maps.load();
        signs.load();
        holograms.load();
        holograms.updateAll();
        listener.reloadBreakable();
    }

    /** Lobby oder null (= zurück zum Ausgangsort). */
    public Location lobby() {
        String s = getConfig().getString("lobby", "");
        if (s == null || s.isBlank()) return null;
        String[] p = s.split(";");
        if (p.length < 4) return null;
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return null;
        try {
            return new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]),
                    p.length > 4 ? Float.parseFloat(p[4]) : 0f, p.length > 5 ? Float.parseFloat(p[5]) : 0f);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public void setLobby(Location l) {
        getConfig().set("lobby", String.format(Locale.ROOT, "%s;%.2f;%.2f;%.2f;%.1f;%.1f",
                l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
        saveConfig();
    }
}

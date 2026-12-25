package de.crafterteam.missilewars.util;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Anbindung an das Turnier-System (Plugin "Turnier", Repo turnier-ct).
 * Läuft per Reflection, damit dieses Plugin ohne das Turnier-Plugin gebaut und gestartet werden kann.
 * Ohne anstehendes Turnierspiel auf diesem Server passiert nichts.
 */
public final class TurnierHook {
    private TurnierHook() {}

    private static ClassLoader loader() {
        Plugin turnier = Bukkit.getPluginManager().getPlugin("Turnier");
        return turnier != null && turnier.isEnabled() ? turnier.getClass().getClassLoader() : null;
    }

    private static Boolean shared;

    /**
     * Gemeinsamer Server: Das Turnier-Plugin läuft hier als Host und hat "shared-server: true".
     * Dann übernimmt dieses Plugin beim Betreten des Servers keine Spieler – sie kommen nur über das Turnier
     * oder den Beitritts-Befehl ins Spiel. Auf einem eigenen Server ändert sich nichts.
     * Liest die config.yml des Turnier-Plugins direkt, damit die Antwort schon beim Start feststeht.
     */
    public static boolean shared() {
        if (shared != null) return shared;
        boolean result = false;
        try {
            Plugin turnier = Bukkit.getPluginManager().getPlugin("Turnier");
            if (turnier != null) {
                java.io.File file = new java.io.File(turnier.getDataFolder(), "config.yml");
                if (file.isFile()) {
                    org.bukkit.configuration.file.YamlConfiguration cfg = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
                    result = cfg.getBoolean("shared-server", false) && !"game".equalsIgnoreCase(cfg.getString("role", "host"));
                }
            }
        } catch (RuntimeException e) {
            result = false;
        }
        shared = result;
        return result;
    }

    /**
     * Gemeinsamer Server: MySQL-Zugangsdaten aus der config.yml des Turnier-Plugins übernehmen, damit sie nur an
     * einer Stelle stehen. Gilt nur im Speicher – die eigene config.yml bleibt unverändert.
     * @param section Abschnitt dieses Plugins mit host, port, database, user, password (z. B. "mysql")
     * @return true, wenn die Daten übernommen wurden
     */
    public static boolean mysql(org.bukkit.configuration.file.FileConfiguration config, String section) {
        if (!shared()) return false;
        try {
            Plugin turnier = Bukkit.getPluginManager().getPlugin("Turnier");
            java.io.File file = new java.io.File(turnier.getDataFolder(), "config.yml");
            org.bukkit.configuration.file.YamlConfiguration cfg = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
            if (!cfg.getBoolean("shared-mysql", true) || !"mysql".equalsIgnoreCase(cfg.getString("storage.type", "sqlite"))) return false;
            for (String key : new String[]{"host", "port", "database", "user", "password"})
                config.set(section + "." + key, cfg.get("storage.mysql." + key));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean api(String method, org.bukkit.entity.Player player) {
        ClassLoader cl = loader();
        if (cl == null) return false;
        try {
            Class<?> api = cl.loadClass("de.crafterteam.turnier.api.TurnierAPI");
            Object value = player == null ? api.getMethod(method).invoke(null) : api.getMethod(method, org.bukkit.entity.Player.class).invoke(null, player);
            return Boolean.TRUE.equals(value);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Gemeinsamer Server: Das Turnier-Plugin liefert ein zusammengeführtes Ressourcenpaket aus – dann kein eigenes senden. */
    public static boolean sharedPack() {
        return shared() && api("sharedPack", null);
    }

    /** Hat der Spieler das gemeinsame Ressourcenpaket des Turnier-Plugins geladen? */
    public static boolean sharedPack(org.bukkit.entity.Player player) {
        return shared() && api("hasSharedPack", player);
    }

    /** Gemeinsamer Server: Spieler zurück in die Turnier-Lobby bringen. @return false, wenn das Turnier-Plugin fehlt */
    public static boolean toLobby(org.bukkit.entity.Player player) {
        ClassLoader cl = loader();
        if (cl == null) return false;
        try {
            cl.loadClass("de.crafterteam.turnier.api.TurnierAPI").getMethod("toLobby", org.bukkit.entity.Player.class).invoke(null, player);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Steht auf diesem Server gerade ein Turnierspiel an? */
    public static boolean active() {
        ClassLoader cl = loader();
        if (cl == null) return false;
        try {
            Object value = cl.loadClass("de.crafterteam.turnier.api.TurnierAPI").getMethod("hasSession").invoke(null);
            return Boolean.TRUE.equals(value);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Neues Ergebnis für den Spielmodus (ID wie in der gamemodes.yml des Turnier-Plugins). */
    public static Result result(String gameMode) {
        return new Result(gameMode);
    }

    public static final class Result {
        private Object handle;
        private Method add;
        private Class<?> type;
        private int count;

        private Result(String gameMode) {
            ClassLoader cl = loader();
            if (cl == null) return;
            try {
                type = cl.loadClass("de.crafterteam.turnier.core.GameResult");
                handle = type.getConstructor(String.class).newInstance(gameMode);
                add = type.getMethod("add", UUID.class, String.class, int.class, int.class, int.class);
            } catch (Throwable t) {
                handle = null;
            }
        }

        /**
         * @param placement  1 = Sieger; Teammitglieder bekommen dieselbe Platzierung
         * @param objectives modus-spezifische Ziele (zählen als "Ziel"-Punkte)
         */
        public Result add(UUID id, String name, int placement, int kills, int objectives) {
            if (handle == null || id == null) return this;
            try {
                add.invoke(handle, id, name == null ? "?" : name, Math.max(1, placement), Math.max(0, kills), Math.max(0, objectives));
                count++;
            } catch (Throwable t) {
                handle = null;
            }
            return this;
        }

        /** Meldet das Ergebnis. @return true, wenn es einem Turnierspiel zugeordnet wurde */
        public boolean send() {
            ClassLoader cl = loader();
            if (handle == null || cl == null || count == 0) return false;
            try {
                Object ok = cl.loadClass("de.crafterteam.turnier.api.TurnierAPI").getMethod("report", type).invoke(null, handle);
                if (Boolean.TRUE.equals(ok)) Bukkit.getLogger().info("[Turnier] Ergebnis gemeldet (" + count + " Spieler).");
                return Boolean.TRUE.equals(ok);
            } catch (Throwable t) {
                Bukkit.getLogger().log(Level.WARNING, "[Turnier] Ergebnis konnte nicht gemeldet werden", t);
                return false;
            }
        }
    }
}

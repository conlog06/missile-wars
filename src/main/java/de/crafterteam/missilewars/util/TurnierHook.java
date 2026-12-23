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

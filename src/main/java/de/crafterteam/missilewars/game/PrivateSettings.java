package de.crafterteam.missilewars.game;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Einstellungen einer privaten Runde (vom Ersteller per GUI änderbar). */
public final class PrivateSettings {

    public static final int[] LAYER_OPTIONS = {15, 24, 32, 40};
    public static final int[] TIME_OPTIONS = {5, 10, 15, 20, 30};
    public static final int[] INTERVAL_OPTIONS = {8, 10, 15, 20, 30};

    private final String code;
    private UUID owner;
    int layers = 15;
    int timeLimit = 15;
    int itemInterval = 15;
    boolean customMissiles = true;
    final Set<String> disabledMissiles = new HashSet<>();

    PrivateSettings(String code, UUID owner) {
        this.code = code;
        this.owner = owner;
    }

    public String code() { return code; }
    public UUID owner() { return owner; }
    void owner(UUID owner) { this.owner = owner; }
    public int layers() { return layers; }
    public int timeLimit() { return timeLimit; }
    public int itemInterval() { return itemInterval; }
    public boolean customMissiles() { return customMissiles; }
    public boolean missileAllowed(String id) { return !disabledMissiles.contains(id); }

    static int next(int[] options, int current) {
        for (int i = 0; i < options.length; i++) if (options[i] == current) return options[(i + 1) % options.length];
        return options[0];
    }
}

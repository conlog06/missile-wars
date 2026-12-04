package de.crafterteam.missilewars.game;

import de.crafterteam.missilewars.MissileWarsPlugin;
import de.crafterteam.missilewars.gui.Gui;
import de.crafterteam.missilewars.map.MapConfig;
import de.crafterteam.missilewars.missile.MissileType;
import de.crafterteam.missilewars.util.Msg;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** GUIs für private Runden: Erstellen/Beitreten und die Einstellungen des Leiters. */
public final class PrivateMenu {

    private PrivateMenu() {
    }

    /** Einstieg aus dem Lobby-Menü. */
    public static void open(MissileWarsPlugin plugin, Player viewer) {
        Game g = plugin.games().get(viewer);
        if (g != null && g.isPrivate()) {
            if (g.isOwner(viewer)) settings(plugin, g, viewer);
            else info(g, viewer);
            return;
        }
        Gui gui = new Gui(3, "<logo> <dim>» <pri>Private Runde").frame();
        boolean may = viewer.hasPermission("missilewars.private");
        gui.set(11, Gui.item(may ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE, may ? "<ok><bold>Private Runde erstellen" : "<mut>Private Runde erstellen",
                "<mut>Eigene Lobby mit Code – du stellst ein:", "<dim>Glas, Zeitlimit, Item-Tempo, Raketen, eigene Raketen",
                "", may ? "<acc>» Erstellen" : "<bad>Nur für VIPs"), may ? p -> {
            p.closeInventory();
            plugin.games().createPrivate(p, null);
        } : null);
        gui.set(15, Gui.item(Material.NAME_TAG, "<info><bold>Mit Code beitreten", "<mut>Befehl: <txt>/privat <code>"), null);
        gui.open(viewer);
    }

    private static void info(Game g, Player viewer) {
        PrivateSettings s = g.privateSettings();
        Gui gui = new Gui(3, "<dim>» <pri>Private Runde <acc>" + s.code()).frame();
        gui.set(13, Gui.item(Material.PAPER, "<pri><bold>Einstellungen", lines(g).toArray(String[]::new)), null);
        gui.open(viewer);
    }

    private static List<String> lines(Game g) {
        PrivateSettings s = g.privateSettings();
        List<String> l = new ArrayList<>();
        l.add("<mut>Code: <acc>" + s.code());
        l.add("<mut>Map: <txt>" + g.map().name());
        l.add("<mut>Glas: <txt>" + s.layers() + " Schichten");
        l.add("<mut>Zeitlimit: <txt>" + s.timeLimit() + " min");
        l.add("<mut>Item alle: <txt>" + s.itemInterval() + " s");
        l.add("<mut>Eigene Raketen: " + (s.customMissiles() ? "<ok>an" : "<bad>aus"));
        l.add("<mut>Gesperrte Raketen: <txt>" + s.disabledMissiles.size());
        l.add("<dim>Keine Elo-Wertung in privaten Runden");
        return l;
    }

    public static void settings(MissileWarsPlugin plugin, Game g, Player viewer) {
        if (!g.isOwner(viewer)) {
            info(g, viewer);
            return;
        }
        PrivateSettings s = g.privateSettings();
        boolean lobby = g.state() == Game.State.WAITING || g.state() == Game.State.COUNTDOWN;
        Gui gui = new Gui(4, "<dim>» <pri>Private Runde <acc>" + s.code()).frame();
        boolean generated = g.map().type() == MapConfig.Type.GENERATED;
        gui.set(10, Gui.item(Material.GLASS, "<info><bold>Glasdicke: " + s.layers(),
                generated ? "<mut>Schichten vor dem Portal" : "<bad>Nur bei generierten Maps", "", "<acc>» Klick: ändern"), lobby && generated ? p -> {
            s.layers = PrivateSettings.next(PrivateSettings.LAYER_OPTIONS, s.layers);
            settings(plugin, g, p);
        } : null);
        gui.set(11, Gui.item(Material.CLOCK, "<info><bold>Zeitlimit: " + s.timeLimit() + " min", "", "<acc>» Klick: ändern"), lobby ? p -> {
            s.timeLimit = PrivateSettings.next(PrivateSettings.TIME_OPTIONS, s.timeLimit);
            settings(plugin, g, p);
        } : null);
        gui.set(12, Gui.item(Material.HOPPER, "<info><bold>Item alle " + s.itemInterval() + " s", "", "<acc>» Klick: ändern"), lobby ? p -> {
            s.itemInterval = PrivateSettings.next(PrivateSettings.INTERVAL_OPTIONS, s.itemInterval);
            settings(plugin, g, p);
        } : null);
        gui.set(13, Gui.item(Material.TNT, "<pri><bold>Raketen auswählen", "<mut>Gesperrt: <txt>" + s.disabledMissiles.size(), "", "<acc>» Öffnen"),
                lobby ? p -> missiles(plugin, g, p) : null);
        gui.set(14, Gui.item(s.customMissiles() ? Material.ECHO_SHARD : Material.GRAY_DYE,
                "<acc><bold>Eigene Raketen: " + (s.customMissiles() ? "<ok>an" : "<bad>aus"),
                "<mut>Spieler bekommen ihre im Editor gebaute", "<mut>aktive Rakete als Item", "", "<acc>» Klick: umschalten"), lobby ? p -> {
            s.customMissiles = !s.customMissiles;
            settings(plugin, g, p);
        } : null);
        gui.set(15, Gui.item(Material.FILLED_MAP, "<pri><bold>Map: " + Msg.esc(g.map().name()), "", "<acc>» Wechseln"),
                lobby ? p -> maps(plugin, g, p) : null);
        gui.set(16, Gui.item(Material.NAME_TAG, "<info><bold>Code: " + s.code(), "<mut>Freunde beitreten mit", "<txt>/privat " + s.code(),
                "", "<acc>» Klick: Code in den Chat"), p -> {
            p.closeInventory();
            p.sendMessage(Msg.prefixed("<mut>Code: <acc><bold>" + s.code() + " ")
                    .append(Msg.mm("<info><u>[Kopieren]").clickEvent(net.kyori.adventure.text.event.ClickEvent.copyToClipboard(s.code()))));
        });
        boolean canStart = lobby && g.playerCount() >= 2;
        gui.set(22, Gui.item(canStart ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE, canStart ? "<ok><bold>Runde starten" : "<mut>Runde starten",
                canStart ? "<mut>Startet in 5 Sekunden" : "<bad>Mindestens 2 Spieler"), canStart ? p -> {
            p.closeInventory();
            if (g.forceStart()) Msg.send(p, "<ok>Die Runde startet!");
        } : null);
        gui.set(31, Gui.item(Material.BARRIER, "<bad>Schließen"), Player::closeInventory);
        gui.open(viewer);
    }

    private static void missiles(MissileWarsPlugin plugin, Game g, Player viewer) {
        PrivateSettings s = g.privateSettings();
        Gui gui = new Gui(4, "<dim>» <pri>Raketen erlauben/sperren").frame();
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
        int i = 0;
        for (MissileType t : MissileType.values()) {
            if (i >= slots.length) break;
            boolean ok = s.missileAllowed(t.id());
            ItemStack it = Gui.item(ok ? t.item() : Material.BARRIER, (ok ? "<ok>" : "<bad>") + "<bold>" + t.displayName(),
                    ok ? "<ok>✔ erlaubt" : "<bad>✘ gesperrt", "", "<acc>» Klick: umschalten");
            gui.set(slots[i++], it, p -> {
                if (!s.disabledMissiles.remove(t.id())) {
                    long allowed = java.util.Arrays.stream(MissileType.values()).filter(x -> s.missileAllowed(x.id())).count();
                    if (allowed <= 1) {
                        Msg.send(p, "<bad>Mindestens eine Rakete muss erlaubt bleiben.");
                        return;
                    }
                    s.disabledMissiles.add(t.id());
                }
                missiles(plugin, g, p);
            });
        }
        gui.set(31, Gui.item(Material.ARROW, "<mut>« Zurück"), p -> settings(plugin, g, p));
        gui.open(viewer);
    }

    private static void maps(MissileWarsPlugin plugin, Game g, Player viewer) {
        Gui gui = new Gui(5, "<dim>» <pri>Map wählen").frame();
        int slot = 10;
        for (MapConfig m : plugin.maps().all()) {
            if (!m.ready() || !m.complete()) continue;
            if (slot % 9 == 8) slot += 2;
            if (slot > 34) break;
            boolean current = m == g.map();
            ItemStack it = Gui.item(current ? Material.FILLED_MAP : Material.MAP, "<pri><bold>" + Msg.esc(m.name()) + (current ? " <ok>(aktuell)" : ""),
                    "<dim>" + m.describe(), "", current ? "<ok>✔ Gewählt" : "<acc>» Wählen");
            gui.set(slot++, current ? Gui.glow(it) : it, current ? null : p -> {
                p.closeInventory();
                g.changePrivateMap(m);
            });
        }
        gui.set(40, Gui.item(Material.ARROW, "<mut>« Zurück"), p -> settings(plugin, g, p));
        gui.open(viewer);
    }
}

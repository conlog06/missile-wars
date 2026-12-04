package de.crafterteam.missilewars.stats;

import de.crafterteam.missilewars.MissileWarsPlugin;
import de.crafterteam.missilewars.gui.Gui;
import de.crafterteam.missilewars.util.Msg;
import net.kyori.adventure.title.Title;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Saisons: jeden Monat eine neue Elo-Saison. Beim ersten Kontakt in der neuen Saison wird pro Spieler
 * abgerechnet (Belohnung nach Rang, "weicher" Reset Richtung Startwert). Funktioniert dadurch auch netzwerkweit mit MySQL.
 * Gespeichert in den Stats: season (aktuelle Saison des Eintrags), season:peak, season:last (z. B. "2026-11;Gold;1234").
 */
public final class Season {

    private final MissileWarsPlugin plugin;

    public Season(MissileWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("season.enabled", true);
    }

    /** Aktuelle Saison, z. B. "2026-12". */
    public String current() {
        return YearMonth.now().toString();
    }

    public String displayName(String id) {
        try {
            YearMonth ym = YearMonth.parse(id);
            String[] m = {"Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember"};
            return m[ym.getMonthValue() - 1] + " " + ym.getYear();
        } catch (RuntimeException e) {
            return id;
        }
    }

    public long daysLeft() {
        LocalDate end = YearMonth.now().atEndOfMonth();
        return ChronoUnit.DAYS.between(LocalDate.now(), end) + 1;
    }

    /** Gehört der Eintrag zur aktuellen Saison? (alte Einträge zählen nicht für die Saison-Rangliste) */
    public boolean inCurrent(StatsManager.Entry e) {
        if (!enabled()) return true;
        String s = e.selected.get("season");
        return s == null ? e.get(StatsManager.Stat.ELO) <= 0 : s.equals(current());
    }

    /** Saisonwechsel für diesen Spieler abrechnen (idempotent). */
    public void check(Player p) {
        if (!enabled()) return;
        String now = current();
        StatsManager.Entry e = plugin.stats().entry(p);
        String last = e.selected.get("season");
        if (now.equals(last)) return;
        plugin.stats().select(p, "season", now);
        int elo = e.get(StatsManager.Stat.ELO);
        if (last == null || elo <= 0) {
            plugin.stats().select(p, "season:peak", String.valueOf(Elo.rating(plugin, e)));
            return;   // erster Kontakt / noch nie gewertet → nichts abzurechnen
        }
        int peak = Math.max(elo, parse(e.selected.get("season:peak"), elo));
        Elo.Tier tier = Elo.tier(peak);   // Belohnung nach höchstem erreichten Rang
        int coins = plugin.getConfig().getInt("season.rewards." + tier.name().toLowerCase(java.util.Locale.ROOT), 0);
        plugin.stats().select(p, "season:last", last + ";" + tier.name() + ";" + peak);
        plugin.stats().select(p, "season:best", bestOf(e.selected.get("season:best"), tier, peak));
        // weicher Reset: Abstand zum Startwert halbieren (resetFactor)
        int start = Elo.start(plugin);
        double factor = plugin.getConfig().getDouble("season.reset-factor", 0.5);
        int next = (int) Math.round(start + (elo - start) * factor);
        plugin.stats().set(p, StatsManager.Stat.ELO, Math.max(100, next));
        plugin.stats().select(p, "season:peak", String.valueOf(next));
        if (coins > 0) plugin.stats().add(p, StatsManager.Stat.COINS, coins);
        Msg.send(p, "<acc><bold>Saison " + displayName(last) + " beendet!</bold> <mut>Höchster Rang: " + tier.colored()
                + " <dim>(" + peak + ")" + (coins > 0 ? " <ok>+" + coins + " Coins" : ""));
        Msg.send(p, "<mut>Neue Saison <txt>" + displayName(now) + "<mut> – deine Elo startet bei <txt>" + next + "<mut>.");
        p.showTitle(Title.title(Msg.mm("<acc><bold>Neue Saison!"), Msg.mm("<mut>Letzte Saison: " + tier.colored() + (coins > 0 ? " <ok>+" + coins + " Coins" : "")),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(600))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
    }

    /** Nach jeder Elo-Änderung: Saison-Höchstwert merken. */
    public void trackPeak(Player p) {
        if (!enabled()) return;
        StatsManager.Entry e = plugin.stats().entry(p);
        int elo = Elo.rating(plugin, e);
        if (elo > parse(e.selected.get("season:peak"), 0)) plugin.stats().select(p, "season:peak", String.valueOf(elo));
    }

    private static String bestOf(String old, Elo.Tier tier, int peak) {
        if (old != null) {
            String[] f = old.split(";");
            if (f.length >= 2 && parse(f[1], 0) >= peak) return old;
        }
        return tier.name() + ";" + peak;
    }

    static int parse(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Übersicht: eigene Saison, Belohnungen, Top 10. */
    public void open(Player p) {
        check(p);
        StatsManager.Entry e = plugin.stats().entry(p);
        int elo = Elo.rating(plugin, e);
        Elo.Tier tier = Elo.tier(elo);
        Gui gui = new Gui(5, "<logo> <dim>» <acc>Saison " + displayName(current())).frame();
        gui.set(4, Gui.item(Material.CLOCK, "<acc><bold>Saison " + displayName(current()),
                "<mut>Endet in <txt>" + daysLeft() + " Tag" + (daysLeft() == 1 ? "" : "en"),
                "<mut>Danach: Belohnung nach höchstem Rang,", "<mut>Elo rückt halb zum Startwert zurück."), null);
        gui.set(11, Gui.item(Material.NETHER_STAR, "<pri><bold>Dein Rang: " + tier.colored(),
                "<mut>Elo: <txt>" + elo, "<mut>Saison-Hoch: <txt>" + parse(e.selected.get("season:peak"), elo),
                "<mut>Belohnung jetzt: <acc>" + plugin.getConfig().getInt("season.rewards." + tier.name().toLowerCase(java.util.Locale.ROOT), 0) + " Coins"), null);
        String last = e.selected.get("season:last");
        if (last != null) {
            String[] f = last.split(";");
            gui.set(15, Gui.item(Material.BOOK, "<mut>Letzte Saison",
                    "<txt>" + displayName(f[0]), f.length > 2 ? "<mut>Rang: " + Elo.tier(parse(f[2], 0)).colored() + " <dim>(" + f[2] + ")" : ""), null);
        }
        // Top 10 der aktuellen Saison
        List<StatsManager.Entry> top = plugin.stats().top(StatsManager.Stat.ELO, 10);
        int[] slots = {19, 20, 21, 22, 23, 24, 25, 28, 29, 30};
        for (int i = 0; i < top.size() && i < slots.length; i++) {
            StatsManager.Entry t = top.get(i);
            int r = Elo.rating(plugin, t);
            gui.set(slots[i], Gui.head(org.bukkit.Bukkit.getOfflinePlayer(t.id), "<acc>#" + (i + 1) + " <txt>" + Msg.esc(t.name),
                    "<mut>Elo: <txt>" + r, Elo.tier(r).colored()), null);
        }
        gui.set(32, Gui.item(Material.GOLD_INGOT, "<acc>Belohnungen", rewardLines()), null);
        gui.open(p);
    }

    private String[] rewardLines() {
        String[] tiers = {"Bronze", "Silber", "Gold", "Platin", "Diamant", "Meister", "Champion"};
        String[] out = new String[tiers.length];
        for (int i = 0; i < tiers.length; i++) {
            out[i] = "<mut>" + tiers[i] + ": <acc>" + plugin.getConfig().getInt("season.rewards." + tiers[i].toLowerCase(java.util.Locale.ROOT), 0) + " Coins";
        }
        return out;
    }
}

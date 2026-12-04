package de.crafterteam.missilewars.hook;

import de.crafterteam.missilewars.MissileWarsPlugin;
import de.crafterteam.missilewars.game.Game;
import de.crafterteam.missilewars.stats.Elo;
import de.crafterteam.missilewars.stats.Progression;
import de.crafterteam.missilewars.stats.StatsManager;
import de.crafterteam.missilewars.stats.StatsManager.Stat;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * PlaceholderAPI: %mw_...%. Nur geladen, wenn PlaceholderAPI installiert ist.
 * Beispiele: %mw_elo%, %mw_rank_colored%, %mw_wins%, %mw_coins%, %mw_top_wins_1_name%, %mw_game_map%.
 */
public final class MissileWarsPlaceholders extends PlaceholderExpansion {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private final MissileWarsPlugin plugin;

    public MissileWarsPlaceholders(MissileWarsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "mw";
    }

    @Override
    public String getAuthor() {
        return "Constantin";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;   // bei /papi reload nicht entladen
    }

    @Override
    public String onRequest(OfflinePlayer off, String params) {
        String key = params.toLowerCase(Locale.ROOT);

        // ── globale Werte ──
        switch (key) {
            case "lobbies", "games" -> {
                return String.valueOf(plugin.games().all().size());
            }
            case "players", "ingame_total" -> {
                int n = 0;
                for (Game g : plugin.games().all()) n += g.playerCount();
                return String.valueOf(n);
            }
            case "season" -> {
                return plugin.season().displayName(plugin.season().current());
            }
            case "season_id" -> {
                return plugin.season().current();
            }
            case "season_days" -> {
                return String.valueOf(plugin.season().daysLeft());
            }
            default -> {
            }
        }
        // %mw_top_<stat>_<platz>_name|value%
        if (key.startsWith("top_")) return top(key);

        if (off == null) return "";
        StatsManager.Entry e = plugin.stats().get(off.getUniqueId());
        Player p = off.getPlayer();

        // ── aktuelle Runde ──
        if (key.startsWith("game_")) {
            Game g = p == null ? null : plugin.games().get(p);
            return switch (key) {
                case "game_map" -> g == null ? "-" : g.map().name();
                case "game_id" -> g == null ? "-" : String.valueOf(g.id());
                case "game_players" -> g == null ? "0" : String.valueOf(g.playerCount());
                case "game_max" -> g == null ? "0" : String.valueOf(g.maxPlayers());
                case "game_team" -> g == null || g.team(p) == null ? "-" : g.team(p).name().toLowerCase(Locale.ROOT);
                case "game_private" -> g != null && g.isPrivate() ? "ja" : "nein";
                case "game_code" -> g != null && g.isPrivate() ? g.privateSettings().code() : "-";
                case "game_state" -> g == null ? "-" : switch (g.state()) {
                    case WAITING -> "Wartet";
                    case COUNTDOWN -> "Startet";
                    case RUNNING -> "Läuft";
                    case ENDING -> "Endet";
                };
                default -> null;
            };
        }
        if (key.equals("ingame")) return p != null && plugin.games().get(p) != null ? "ja" : "nein";

        // ── Spieler-Stats ──
        int elo = Elo.rating(plugin, e);
        switch (key) {
            case "elo":
                return String.valueOf(elo);
            case "rank":
                return Elo.tier(elo).name();
            case "rank_colored":
                return LEGACY.serialize(de.crafterteam.missilewars.util.Msg.mm(Elo.tier(elo).colored()));
            case "level":
                return e == null ? "1" : String.valueOf(Progression.level(e));
            case "coins":
                return p != null ? String.valueOf(plugin.shop().coins(p)) : String.valueOf(e == null ? 0 : e.get(Stat.COINS));
            case "kdr": {
                int k = e == null ? 0 : e.get(Stat.KILLS), d = e == null ? 0 : e.get(Stat.DEATHS);
                return String.format(Locale.ROOT, "%.2f", d == 0 ? k : k / (double) d);
            }
            case "winrate": {
                int w = e == null ? 0 : e.get(Stat.WINS), g = e == null ? 0 : e.get(Stat.GAMES);
                return g == 0 ? "0" : String.valueOf(Math.round(w * 100.0 / g));
            }
            case "winstreak":
                return e == null ? "0" : e.selected.getOrDefault("winstreak", "0");
            case "season_peak":
                return e == null ? String.valueOf(elo) : e.selected.getOrDefault("season:peak", String.valueOf(elo));
            case "quests_done":
                return p == null ? "0" : String.valueOf(plugin.progression().questsDone(p));
            default:
                break;
        }
        Stat st = Stat.parse(key);
        if (st != null) return String.valueOf(st == Stat.ELO ? elo : e == null ? 0 : e.get(st));
        return null;   // unbekannt
    }

    private String top(String key) {
        // top_<stat>_<n>_<name|value>
        String[] f = key.split("_");
        if (f.length < 4) return null;
        Stat st = Stat.parse(f[1]);
        if (st == null) return null;
        int n;
        try {
            n = Integer.parseInt(f[2]);
        } catch (NumberFormatException ex) {
            return null;
        }
        if (n < 1 || n > 100) return null;
        List<StatsManager.Entry> top = plugin.stats().top(st, n);
        if (top.size() < n) return f[3].equals("name") ? "-" : "0";
        StatsManager.Entry e = top.get(n - 1);
        return f[3].equals("name") ? e.name : String.valueOf(st == Stat.ELO ? Elo.rating(plugin, e) : e.get(st));
    }
}

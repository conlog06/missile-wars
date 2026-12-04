package de.crafterteam.missilewars.missile;

import de.crafterteam.missilewars.MissileWarsPlugin;
import de.crafterteam.missilewars.game.Game;
import de.crafterteam.missilewars.game.PlayerSnapshot;
import de.crafterteam.missilewars.gui.Gui;
import de.crafterteam.missilewars.map.VoidGenerator;
import de.crafterteam.missilewars.util.Msg;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Eigene Raketen: im Editor (eigene Void-Welt, ein Bauplatz pro Spieler) bauen, in 3 Plätzen speichern,
 * einen als "aktiv" wählen. In privaten Runden (optional auch öffentlich) bekommt man sie als Item.
 * Gespeichert in den Stats (selected "cm:1".."cm:3") – damit auch per MySQL netzwerkweit.
 */
public final class CustomMissiles implements Listener {

    public static final String ITEM_ID = "custom";
    public static final String WORLD = "mw_editor";
    public static final int SLOTS = 3;
    // Bauraum relativ zum Platz-Ursprung: x -2..2 (seitlich), y 0..4 (hoch), z 0..13 (nach vorne = Süden)
    private static final int BASE_Y = 100, SPACING = 48;
    /** Bauraum: halbe Breite, Höhe, Länge – wächst mit dem Block-Limit des Rangs. */
    record Box(int halfW, int height, int length) {}
    private static final Box MAX_BOX = new Box(5, 11, 32);

    static Box boxFor(int limit) {
        if (limit <= 60) return new Box(2, 5, 14);
        if (limit <= 150) return new Box(3, 7, 20);
        if (limit <= 300) return new Box(4, 9, 26);
        return MAX_BOX;
    }

    private final Map<UUID, Box> boxes = new HashMap<>();

    private Box box(Player p) {
        return boxes.computeIfAbsent(p.getUniqueId(), id -> boxFor(maxBlocks(p)));
    }

    /** Erlaubte Bauteile (weiße Terrakotta = wird zur Teamfarbe). */
    public static final Set<Material> PALETTE = EnumSet.of(Material.OBSERVER, Material.STICKY_PISTON, Material.PISTON,
            Material.SLIME_BLOCK, Material.HONEY_BLOCK, Material.TNT, Material.REDSTONE_BLOCK, MissileType.TEAM_ACCENT);
    private static final Set<Material> ENGINE = EnumSet.of(Material.OBSERVER, Material.STICKY_PISTON, Material.PISTON);

    private final MissileWarsPlugin plugin;
    private final NamespacedKey slotKey;
    private final Map<UUID, Integer> plots = new HashMap<>();
    private final Map<UUID, PlayerSnapshot> snapshots = new HashMap<>();
    private final Map<UUID, List<Entity>> labels = new HashMap<>();
    private final Map<String, List<MissileType.Part>> parseCache = new HashMap<>();

    public CustomMissiles(MissileWarsPlugin plugin) {
        this.plugin = plugin;
        this.slotKey = new NamespacedKey(plugin, "cmslot");
    }

    // ── Gespeicherte Raketen ─────────────────────────────────────────

    public record Design(String name, List<MissileType.Part> parts) {
        public long tnt() {
            return parts.stream().filter(MissileType.Part::isTnt).count();
        }
    }

    public int maxBlocks() {
        return Math.max(4, plugin.getConfig().getInt("custom-missiles.max-blocks", 45));
    }

    /** Block-Limit nach Rang: höchste Permission missilewars.editor.<stufe> aus custom-missiles.rank-limits. */
    public int maxBlocks(Player p) {
        int max = maxBlocks();
        org.bukkit.configuration.ConfigurationSection sec = plugin.getConfig().getConfigurationSection("custom-missiles.rank-limits");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                if (p.hasPermission("missilewars.editor." + k)) max = Math.max(max, sec.getInt(k));
            }
        }
        return Math.min(max, 2000);
    }

    /** Standard: so viel TNT wie die stärkste eingebaute Rakete. */
    /** TNT-Limit nach Rang: höchste Permission missilewars.editor.<stufe> aus custom-missiles.rank-tnt. */
    public int maxTnt(Player p) {
        int max = maxTnt();
        org.bukkit.configuration.ConfigurationSection sec = plugin.getConfig().getConfigurationSection("custom-missiles.rank-tnt");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                if (p.hasPermission("missilewars.editor." + k)) max = Math.max(max, sec.getInt(k));
            }
        }
        return max;
    }

    public int maxTnt() {
        long builtIn = 0;
        for (MissileType t : MissileType.values()) builtIn = Math.max(builtIn, t.tntCount());
        return Math.max(1, plugin.getConfig().getInt("custom-missiles.max-tnt", (int) builtIn));
    }

    public Design design(Player p, int slot) {
        String raw = plugin.stats().selected(p, "cm:" + slot, "");
        if (raw == null || raw.isBlank()) return null;
        int bar = raw.indexOf('|');
        if (bar < 0) return null;
        List<MissileType.Part> parts = parse(raw.substring(bar + 1));
        return parts == null || parts.isEmpty() ? null : new Design(raw.substring(0, bar), parts);
    }

    public int activeSlot(Player p) {
        try {
            return Integer.parseInt(plugin.stats().selected(p, "cm:active", "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private List<MissileType.Part> parse(String data) {
        List<MissileType.Part> cached = parseCache.get(data);
        if (cached != null) return cached;
        List<MissileType.Part> out = new ArrayList<>();
        for (String s : data.split(";")) {
            String[] f = s.split(",");
            if (f.length < 5) continue;
            try {
                Material m = Material.valueOf(f[3]);
                if (!PALETTE.contains(m)) continue;
                BlockFace face = "-".equals(f[4]) ? null : BlockFace.valueOf(f[4]);
                out.add(new MissileType.Part(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]), m, face));
            } catch (IllegalArgumentException ignored) {
                // ungültiger Eintrag
            }
        }
        List<MissileType.Part> res = List.copyOf(out);
        if (parseCache.size() > 500) parseCache.clear();
        parseCache.put(data, res);
        return res;
    }

    private static String serialize(String name, List<MissileType.Part> parts) {
        StringBuilder b = new StringBuilder(name).append('|');
        for (MissileType.Part p : parts) {
            b.append(p.x()).append(',').append(p.y()).append(',').append(p.z()).append(',')
                    .append(p.material().name()).append(',').append(p.facing() == null ? "-" : p.facing().name()).append(';');
        }
        return b.toString();
    }

    // ── Items für die Runde ──────────────────────────────────────────

    /** Item der aktiven eigenen Rakete oder null. */
    public ItemStack activeItem(Player p) {
        int slot = activeSlot(p);
        Design d = slot > 0 ? design(p, slot) : null;
        if (d == null) return null;
        ItemStack it = new ItemStack(Material.ECHO_SHARD);
        it.editMeta(meta -> {
            meta.displayName(Msg.mm("<acc><bold>★ " + Msg.esc(d.name())).decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Msg.mm("<mut>Deine eigene Rakete").decoration(TextDecoration.ITALIC, false),
                    Msg.mm("<dim>Blöcke: <txt>" + d.parts().size() + " <dim>| Ladung: <bad>" + d.tnt() + " TNT").decoration(TextDecoration.ITALIC, false),
                    Msg.mm("<dim>Rechtsklick auf einen Block (Vorschau beim Halten)").decoration(TextDecoration.ITALIC, false)));
            meta.getPersistentDataContainer().set(plugin.items().key(), PersistentDataType.STRING, ITEM_ID);
            meta.getPersistentDataContainer().set(slotKey, PersistentDataType.INTEGER, slot);
            meta.setEnchantmentGlintOverride(true);
        });
        return it;
    }

    /** Bauteile einer eigenen Rakete im Item (null = kein Custom-Item). */
    public List<MissileType.Part> partsOf(Player p, ItemStack it) {
        if (!ITEM_ID.equals(plugin.items().idOf(it))) return null;
        Integer slot = it.getItemMeta().getPersistentDataContainer().get(slotKey, PersistentDataType.INTEGER);
        Design d = slot == null ? null : design(p, slot);
        return d == null ? null : d.parts();
    }

    // ── Editor ───────────────────────────────────────────────────────

    public boolean inEditor(Player p) {
        return plots.containsKey(p.getUniqueId());
    }

    private World world() {
        World w = Bukkit.getWorld(WORLD);
        if (w == null) {
            w = new WorldCreator(WORLD).generator(new VoidGenerator()).createWorld();
            if (w != null) {
                w.setGameRule(org.bukkit.GameRules.ADVANCE_TIME, false);
                w.setGameRule(org.bukkit.GameRules.ADVANCE_WEATHER, false);
                w.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
                w.setGameRule(org.bukkit.GameRules.RANDOM_TICK_SPEED, 0);
                w.setTime(6000);
                w.setAutoSave(false);
            }
        }
        return w;
    }

    private int freePlot() {
        int i = 0;
        while (plots.containsValue(i)) i++;
        return i;
    }

    private Location origin(World w, int plot) {
        return new Location(w, plot * SPACING, BASE_Y, 0);
    }

    public void enter(Player p) {
        if (inEditor(p)) {
            menu(p);
            return;
        }
        Game g = plugin.games().get(p);
        if (g != null && g.state() == Game.State.RUNNING && g.team(p) != null) {
            Msg.send(p, "<bad>Nicht während einer laufenden Runde.");
            return;
        }
        World w = world();
        if (w == null) {
            Msg.send(p, "<bad>Editor-Welt konnte nicht erstellt werden.");
            return;
        }
        if (g != null) g.leave(p, false);
        int plot = freePlot();
        plots.put(p.getUniqueId(), plot);
        boxes.put(p.getUniqueId(), boxFor(maxBlocks(p)));   // Rang kann sich geändert haben
        snapshots.put(p.getUniqueId(), PlayerSnapshot.capture(p));
        Location o = origin(w, plot);
        buildPlot(o, p);
        PlayerSnapshot.reset(p);
        p.teleport(o.clone().add(5.5, 1, 6.5).setDirection(new org.bukkit.util.Vector(-1, -0.3, 0)));
        p.setGameMode(GameMode.CREATIVE);
        p.getInventory().clear();
        Material[] pal = {Material.OBSERVER, Material.STICKY_PISTON, Material.SLIME_BLOCK, Material.HONEY_BLOCK,
                Material.TNT, Material.REDSTONE_BLOCK, MissileType.TEAM_ACCENT, Material.PISTON};
        for (int i = 0; i < pal.length; i++) p.getInventory().setItem(i, new ItemStack(pal[i], 64));
        p.getInventory().setItem(8, Gui.item(Material.NETHER_STAR, "<pri><bold>Raketen-Editor", "<mut>Speichern, Laden, Verlassen"));
        int active = activeSlot(p);
        if (active > 0 && design(p, active) != null) load(p, active);
        Msg.send(p, "<pri>Raketen-Editor: <mut>Bau im weißen Feld. Vorne = gelbe Seite (Flugrichtung). "
                + "<dim>Max " + maxBlocks(p) + " Blöcke, " + maxTnt(p) + " TNT, mind. 1 Antrieb (Observer/Kolben).");
        Msg.send(p, "<mut>Weiße Terrakotta wird zur Teamfarbe. <txt>Netherstern <mut>= Speichern/Laden/Verlassen.");
    }

    private void buildPlot(Location o, Player p) {
        World w = o.getWorld();
        Box bx = box(p);
        int ox = o.getBlockX(), oz = o.getBlockZ();
        // ganze Fläche (größter Bauraum) neu legen, damit kein alter Boden übrig bleibt
        for (int x = -MAX_BOX.halfW() - 3; x <= MAX_BOX.halfW() + 3; x++) {
            for (int z = -3; z <= MAX_BOX.length() + 3; z++) {
                boolean inBox = Math.abs(x) <= bx.halfW() && z >= 0 && z < bx.length();
                boolean front = Math.abs(x) <= bx.halfW() + 3 && z >= bx.length() && z <= bx.length() + 2;
                boolean ring = Math.abs(x) <= bx.halfW() + 3 && z >= -3 && z <= bx.length() + 2;
                Material m = inBox ? Material.WHITE_CONCRETE : front ? Material.YELLOW_CONCRETE : ring ? Material.GRAY_CONCRETE : Material.AIR;
                w.getBlockAt(ox + x, BASE_Y - 1, oz + z).setType(m, false);
            }
        }
        clearBox(o);
        removeLabels(p);
        List<Entity> ls = new ArrayList<>();
        ls.add(label(new Location(w, ox + 0.5, BASE_Y + bx.height() + 0.8, oz + bx.length() + 1.5), "<acc><bold>▼ VORNE</bold> <mut>(Flugrichtung)"));
        ls.add(label(new Location(w, ox + 0.5, BASE_Y + bx.height() + 0.8, oz - 1.5), "<mut>Heck <dim>(Antrieb)"));
        labels.put(p.getUniqueId(), ls);
    }

    private Entity label(Location l, String text) {
        return l.getWorld().spawn(l, TextDisplay.class, td -> {
            td.text(Msg.mm(text));
            td.setBillboard(Display.Billboard.CENTER);
            td.setPersistent(false);
        });
    }

    private void removeLabels(Player p) {
        List<Entity> ls = labels.remove(p.getUniqueId());
        if (ls != null) ls.forEach(Entity::remove);
    }

    private boolean inBox(Player p, Block b) {
        Integer plot = plots.get(p.getUniqueId());
        if (plot == null || !b.getWorld().getName().equals(WORLD)) return false;
        int lx = b.getX() - plot * SPACING, ly = b.getY() - BASE_Y, lz = b.getZ();
        Box bx = box(p);
        return Math.abs(lx) <= bx.halfW() && ly >= 0 && ly < bx.height() && lz >= 0 && lz < bx.length();
    }

    private void clearBox(Location o) {
        World w = o.getWorld();
        for (int x = -MAX_BOX.halfW(); x <= MAX_BOX.halfW(); x++)
            for (int y = 0; y < MAX_BOX.height(); y++)
                for (int z = 0; z < MAX_BOX.length(); z++) w.getBlockAt(o.getBlockX() + x, BASE_Y + y, o.getBlockZ() + z).setType(Material.AIR, false);
    }

    /** Bauraum einlesen und prüfen. Fehlertext oder null. */
    private String scan(Player p, List<MissileType.Part> out) {
        Location o = origin(world(), plots.get(p.getUniqueId()));
        int minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        List<MissileType.Part> raw = new ArrayList<>();
        Box bx = box(p);
        for (int x = -bx.halfW(); x <= bx.halfW(); x++)
            for (int y = 0; y < bx.height(); y++)
                for (int z = 0; z < bx.length(); z++) {
                    Block b = o.getWorld().getBlockAt(o.getBlockX() + x, BASE_Y + y, o.getBlockZ() + z);
                    if (b.getType().isAir()) continue;
                    if (!PALETTE.contains(b.getType())) return "Nicht erlaubter Block: " + b.getType().name().toLowerCase();
                    BlockData d = b.getBlockData();
                    BlockFace face = d instanceof Directional dir ? dir.getFacing() : null;
                    raw.add(new MissileType.Part(x, y, z, b.getType(), face));
                    minY = Math.min(minY, y);
                    minZ = Math.min(minZ, z);
                }
        if (raw.isEmpty()) return "Der Bauraum ist leer.";
        long tnt = raw.stream().filter(MissileType.Part::isTnt).count();
        if (tnt == 0) return "Mindestens 1 TNT nötig.";
        if (raw.stream().noneMatch(pt -> ENGINE.contains(pt.material()))) return "Mindestens 1 Antrieb nötig (Observer oder Kolben).";
        if (raw.size() > maxBlocks(p)) return "Zu viele Blöcke: " + raw.size() + "/" + maxBlocks(p) + " <dim>(höherer Rang = mehr Blöcke)";
        if (tnt > maxTnt(p)) return "Zu viel TNT: " + tnt + "/" + maxTnt(p) + " <dim>(höherer Rang = mehr TNT)";
        for (MissileType.Part pt : raw) out.add(new MissileType.Part(pt.x(), pt.y() - minY, pt.z() - minZ, pt.material(), pt.facing()));
        return null;
    }

    public void save(Player p, int slot) {
        List<MissileType.Part> parts = new ArrayList<>();
        String err = scan(p, parts);
        if (err != null) {
            Msg.send(p, "<bad>" + err);
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1f);
            return;
        }
        Design old = design(p, slot);
        String name = old != null ? old.name() : "Rakete " + slot;
        plugin.stats().select(p, "cm:" + slot, serialize(name, parts));
        if (activeSlot(p) == 0) plugin.stats().select(p, "cm:active", String.valueOf(slot));
        plugin.stats().save();
        long tnt = parts.stream().filter(MissileType.Part::isTnt).count();
        Msg.send(p, "<ok>Gespeichert in Platz " + slot + ": <txt>" + Msg.esc(name) + " <dim>(" + parts.size() + " Blöcke, " + tnt + " TNT)");
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 0.8f, 1.2f);
    }

    public void load(Player p, int slot) {
        Design d = design(p, slot);
        if (d == null) {
            Msg.send(p, "<bad>Platz " + slot + " ist leer.");
            return;
        }
        Location o = origin(world(), plots.get(p.getUniqueId()));
        clearBox(o);
        for (MissileType.Part pt : d.parts()) {
            Box bx = box(p);
            if (Math.abs(pt.x()) > bx.halfW() || pt.y() >= bx.height() || pt.z() >= bx.length()) continue;
            Block b = o.getWorld().getBlockAt(o.getBlockX() + pt.x(), BASE_Y + pt.y(), o.getBlockZ() + pt.z());
            BlockData data = pt.material().createBlockData();
            if (pt.facing() != null && data instanceof Directional dir && dir.getFaces().contains(pt.facing())) dir.setFacing(pt.facing());
            b.setBlockData(data, false);
        }
    }

    public void rename(Player p, int slot, String name) {
        Design d = design(p, slot);
        if (d == null) {
            Msg.send(p, "<bad>Platz " + slot + " ist leer.");
            return;
        }
        String clean = name.replaceAll("[^A-Za-z0-9 äöüÄÖÜß_\\-]", "").trim();
        if (clean.isEmpty() || clean.length() > 20) {
            Msg.send(p, "<bad>Name: 1–20 Zeichen (Buchstaben, Zahlen, Leerzeichen).");
            return;
        }
        plugin.stats().select(p, "cm:" + slot, serialize(clean, d.parts()));
        Msg.send(p, "<ok>Platz " + slot + " heißt jetzt <txt>" + Msg.esc(clean));
    }

    public void setActive(Player p, int slot) {
        if (design(p, slot) == null) {
            Msg.send(p, "<bad>Platz " + slot + " ist leer.");
            return;
        }
        plugin.stats().select(p, "cm:active", String.valueOf(slot));
        Msg.send(p, "<ok>Aktive Rakete: <txt>" + Msg.esc(design(p, slot).name()) + " <dim>(kommt in privaten Runden)");
    }

    public void exit(Player p) {
        Integer plot = plots.remove(p.getUniqueId());
        if (plot == null) return;
        removeLabels(p);
        World w = Bukkit.getWorld(WORLD);
        if (w != null) clearBox(origin(w, plot));
        boxes.remove(p.getUniqueId());
        PlayerSnapshot snap = snapshots.remove(p.getUniqueId());
        if (snap != null) snap.restore(p, plugin.lobby());
        else p.setGameMode(GameMode.ADVENTURE);
        // danach direkt wieder in eine Runde (nicht beim Verlassen des Servers)
        if (p.isOnline() && plugin.isEnabled() && plugin.getConfig().getBoolean("custom-missiles.join-after-exit", true)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && !inEditor(p) && plugin.games().get(p) == null) plugin.games().quickJoin(p, null, false);
            }, 5L);
        }
    }

    public void exitAll() {
        for (UUID id : new ArrayList<>(plots.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) exit(p);
        }
    }

    /** Übersicht: 3 Plätze, je Klick ein Untermenü. */
    public void menu(Player viewer) {
        boolean editing = inEditor(viewer);
        Gui gui = new Gui(4, "<logo> <dim>» <pri>Eigene Raketen").frame();
        int active = activeSlot(viewer);
        int[] slots = {11, 13, 15};
        for (int s = 1; s <= SLOTS; s++) {
            int slot = s;
            Design d = design(viewer, s);
            ItemStack it = d == null
                    ? Gui.item(Material.GRAY_DYE, "<mut>Platz " + s + " <dim>(leer)", editing ? "<acc>» Klick: hier speichern" : "<dim>Im Editor bauen & speichern")
                    : Gui.item(Material.TNT, "<pri><bold>" + Msg.esc(d.name()) + (active == s ? " <ok>(aktiv)" : ""),
                    "<mut>Platz " + s, "<dim>Blöcke: <txt>" + d.parts().size() + " <dim>| TNT: <bad>" + d.tnt(),
                    "", "<acc>» Klick: Optionen");
            if (d != null && active == s) Gui.glow(it);
            gui.set(slots[s - 1], it, p -> slotMenu(p, slot));
        }
        if (editing) {
            gui.set(29, Gui.item(Material.BARRIER, "<bad>Bauraum leeren"), p -> {
                clearBox(origin(world(), plots.get(p.getUniqueId())));
                p.closeInventory();
            });
            gui.set(31, Gui.item(Material.OAK_DOOR, "<mut>Editor verlassen"), p -> {
                p.closeInventory();
                exit(p);
            });
        } else {
            gui.set(31, Gui.item(Material.CRAFTING_TABLE, "<ok><bold>Editor öffnen", "<mut>Eigene Rakete bauen"), p -> {
                p.closeInventory();
                enter(p);
            });
        }
        gui.set(33, Gui.item(Material.NAME_TAG, "<mut>Umbenennen", "<txt>/mw editor name <platz> <name>"), null);
        gui.open(viewer);
    }

    private void slotMenu(Player viewer, int slot) {
        boolean editing = inEditor(viewer);
        Design d = design(viewer, slot);
        if (d == null) {
            if (editing) {
                save(viewer, slot);
                menu(viewer);
            }
            return;
        }
        Gui gui = new Gui(3, "<dim>» <pri>" + Msg.esc(d.name())).frame();
        gui.set(10, Gui.item(Material.LIME_DYE, "<ok><bold>Als aktiv wählen", "<mut>Diese Rakete bekommst du in Runden"), p -> {
            setActive(p, slot);
            menu(p);
        });
        if (editing) {
            gui.set(12, Gui.item(Material.WRITABLE_BOOK, "<acc><bold>Überschreiben", "<mut>Aktuellen Bauraum hier speichern"), p -> {
                save(p, slot);
                menu(p);
            });
            gui.set(14, Gui.item(Material.CHEST, "<info><bold>In den Bauraum laden"), p -> {
                load(p, slot);
                p.closeInventory();
            });
        }
        gui.set(16, Gui.item(Material.LAVA_BUCKET, "<bad><bold>Löschen"), p -> {
            plugin.stats().select(p, "cm:" + slot, "");
            if (activeSlot(p) == slot) plugin.stats().select(p, "cm:active", "0");
            Msg.send(p, "<mut>Platz " + slot + " gelöscht.");
            menu(p);
        });
        gui.set(22, Gui.item(Material.ARROW, "<mut>« Zurück"), this::menu);
        gui.open(viewer);
    }

    // ── Events im Editor ─────────────────────────────────────────────

    private static boolean editorWorld(World w) {
        return w != null && w.getName().equals(WORLD);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlace(BlockPlaceEvent e) {
        if (!editorWorld(e.getBlock().getWorld())) return;
        if (!inBox(e.getPlayer(), e.getBlock()) || !PALETTE.contains(e.getBlock().getType())) {
            e.setCancelled(true);
            Msg.send(e.getPlayer(), "<bad>Nur Raketen-Blöcke im weißen Bauraum.");
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBreak(BlockBreakEvent e) {
        if (editorWorld(e.getBlock().getWorld()) && !inBox(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (!editorWorld(e.getPlayer().getWorld())) return;
        ItemStack it = e.getItem();
        if (it != null && it.getType() == Material.NETHER_STAR) {
            e.setCancelled(true);
            menu(e.getPlayer());
            return;
        }
        // nur Bauteile setzen – keine Spawn-Eier, Feuerzeuge usw.
        if (it != null && !PALETTE.contains(it.getType())) e.setCancelled(true);
    }

    @EventHandler
    public void onPrime(TNTPrimeEvent e) {
        if (editorWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (editorWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (editorWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (editorWorld(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo().getY() < BASE_Y - 30 && inEditor(e.getPlayer())) {
            Location o = origin(e.getPlayer().getWorld(), plots.get(e.getPlayer().getUniqueId()));
            e.getPlayer().teleport(o.clone().add(5.5, 1, 6.5));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        exit(e.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        if (editorWorld(e.getFrom()) && inEditor(e.getPlayer())) {
            Integer plot = plots.remove(e.getPlayer().getUniqueId());
            removeLabels(e.getPlayer());
            if (plot != null) clearBox(origin(e.getFrom(), plot));
            PlayerSnapshot snap = snapshots.remove(e.getPlayer().getUniqueId());
            if (snap != null) snap.restoreHere(e.getPlayer());
        }
    }
}

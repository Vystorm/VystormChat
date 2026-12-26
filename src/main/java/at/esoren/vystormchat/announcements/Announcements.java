package at.esoren.vystormchat.announcements;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.format.Formats;

import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/**
 * Announcement planner: timed broadcasts managed in a dialog ({@code /vchat announcements}). Each announcement has a
 * text (MiniMessage or {@code &} codes), an interval in minutes, an optional world and an on/off switch. Kept in
 * {@code announcements.yml}; the last broadcast time survives a restart.
 * Server thread only.
 * Internal, not API.
 */
public final class Announcements {
    static final int MAX = 50, MAX_TEXT = 256;

    /** Internal, not API. */
    public record Announcement(int id, String text, int minutes, String world, boolean enabled) {
        /** Internal, not API. */
        public Announcement {
            minutes = Math.clamp(minutes, 1, 10_080);
            world = world == null ? "" : world.strip();
            text = text == null ? "" : text;
        }
    }

    /** Pure timer rule: due when it never ran or {@code minutes} passed since the last run. */
    static boolean due(Announcement a, Long last, long now) { return a.enabled() && (last == null || now - last >= a.minutes() * 60_000L); }

    private final ChatPlugin plugin;
    private final Path file;
    private final Map<Integer, Announcement> entries = new TreeMap<>();
    private final Map<Integer, Long> lastSent = new HashMap<>();
    private int nextId = 1;
    /** The YAML error the file had when it was read; the file is copied aside before the first write (1.17.1). */
    private String problem;

    /** Internal, not API. */
    public Announcements(ChatPlugin plugin, Path file) {
        this.plugin = plugin;
        this.file = file;
        if (!Files.exists(file)) return;
        problem = plugin.core().data().yaml().problem(file.toFile());
        if (problem != null) {
            plugin.getLogger().severe("announcements.yml has a YAML error at " + problem
                    + "; its announcements are not loaded. The file stays as it is until an announcement changes, then it is copied aside first.");
            return;
        }
        ConfigurationSection all = YamlConfiguration.loadConfiguration(file.toFile()).getConfigurationSection("announcements");
        boolean migrateSchedule = false;
        if (all != null) for (String key : all.getKeys(false)) try {
            int id = Integer.parseInt(key);
            ConfigurationSection s = all.getConfigurationSection(key);
            if (s == null || s.getString("text", "").isBlank()) continue;
            entries.put(id, new Announcement(id, s.getString("text"), s.getInt("minutes", 15), s.getString("world", ""), s.getBoolean("enabled", true)));
            if (!s.contains("last-broadcast")) migrateSchedule = true;
            lastSent.put(id, s.getLong("last-broadcast", System.currentTimeMillis()));
            nextId = Math.max(nextId, id + 1);
        } catch (NumberFormatException ignored) { /* damaged row */ }
        if (migrateSchedule) save();


    }

    boolean enabled() { return plugin.getConfig().getBoolean("announcements.enabled", true) && !plugin.off(Settings.Feature.CHAT); }
    List<Announcement> all() { return List.copyOf(entries.values()); }

    /** Every 20 seconds from the plugin timer. Internal, not API. */
    public void tick() {
        if (!enabled() || entries.isEmpty()) return;
        long now = System.currentTimeMillis();
        Announcement oldest = entries.values().stream().filter(a -> due(a, lastSent.get(a.id()), now))
                .min(Comparator.comparingLong(a -> lastSent.getOrDefault(a.id(), 0L) + a.minutes() * 60_000L)).orElse(null);
        if (oldest != null) {
            broadcast(oldest);
            lastSent.put(oldest.id(), now);
            save();
        }
    }

    private void broadcast(Announcement a) {
        Component body = Formats.loose(a.text());
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!a.world().isEmpty() && !player.getWorld().getName().equalsIgnoreCase(a.world())) continue;
            plugin.core().compat().platform().sendMessage(player, plugin.lang().component(player, "announce.prefix").append(body));
        }
    }

    private boolean save() {
        YamlConfiguration y = new YamlConfiguration();
        y.createSection("announcements");
        for (Announcement a : entries.values()) {
            String p = "announcements." + a.id() + ".";
            y.set(p + "last-broadcast", lastSent.getOrDefault(a.id(), System.currentTimeMillis()));
            y.set(p + "text", a.text()); y.set(p + "minutes", a.minutes()); y.set(p + "world", a.world()); y.set(p + "enabled", a.enabled());
        }
        try {
            Files.createDirectories(file.getParent());
            if (problem != null && Files.exists(file)) {
                var yaml = plugin.core().data().yaml();
                // never write over the broken file unless its copy exists (Core logs the copy or why it failed)
                if (yaml.backupBroken(file.toFile(), plugin.getLogger()) == null && yaml.problem(file.toFile()) != null)
                    throw new IOException("the broken file could not be copied aside");
            }
            problem = null;
            plugin.core().data().files().write(file, y.saveToString().getBytes(StandardCharsets.UTF_8)); return true; }
        catch (IOException failure) { plugin.getLogger().warning("announcements.yml not saved: " + failure.getMessage()); return false; }
    }

    /** Internal, not API. */
    public boolean put(Announcement a) {
        Announcement old = entries.put(a.id(), a);
        if (save()) { lastSent.putIfAbsent(a.id(), System.currentTimeMillis()); return true; }
        if (old == null) entries.remove(a.id()); else entries.put(a.id(), old);
        return false;
    }

    // ---------------------------------------------------------------- dialogs

    private Lang lang() { return plugin.lang(); }

    /** The planner: one button per announcement, plus "new". Internal, not API. */
    public void open(Player player) {
        Lang lang = lang();
        if (!player.hasPermission("vystormchat.announce")) { lang.send(player, "no-permission"); return; }
        if (!enabled()) { lang.send(player, "feature-off"); return; }
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(lang.component(player, entries.isEmpty() ? "announce.empty" : "announce.intro"), 300));
        List<DialogButton> buttons = new ArrayList<>();
        for (Announcement a : entries.values()) {
            String preview = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Formats.loose(a.text()));
            if (preview.length() > 40) preview = preview.substring(0, 39) + "…";
            buttons.add(new DialogButton(lang.component(player, a.enabled() ? "announce.row" : "announce.row-off", "id", a.id(), "minutes", a.minutes(), "text", preview),
                    (who, response) -> edit(who, a.id())));
        }
        if (entries.size() < MAX) buttons.add(new DialogButton(lang.component(player, "announce.new"), (who, response) -> edit(who, 0)));
        plugin.core().dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "announce.title"), body, List.of(), buttons,
                p -> p.isOnline() && p.hasPermission("vystormchat.announce"), () -> {}, lang.plain(player, "dialog.cancel"), 1));
    }

    /** Edit dialog; {@code id} 0 creates a new announcement. */
    void edit(Player player, int id) {
        Lang lang = lang();
        Announcement current = entries.get(id);
        List<DialogInput> inputs = List.of(
                DialogInput.text("text", lang.component(player, "announce.input-text")).initial(current == null ? "" : current.text()).maxLength(MAX_TEXT).width(320).build(),
                DialogInput.text("minutes", lang.component(player, "announce.input-minutes")).initial(current == null ? "15" : Integer.toString(current.minutes())).maxLength(6).build(),
                DialogInput.text("world", lang.component(player, "announce.input-world")).initial(current == null ? "" : current.world()).maxLength(64).build());
        List<DialogButton> buttons = new ArrayList<>();
        buttons.add(new DialogButton(lang.component(player, "announce.save"), (who, response) -> {
            Announcement draft = draft(who, current, response.getText("text"), response.getText("minutes"), response.getText("world"));
            if (draft != null && saveDraft(who, current, draft)) {
                lang.send(who, "announce.saved", "id", draft.id());
                open(who);
            }
        }));
        if (current != null) {
            buttons.add(new DialogButton(lang.component(player, current.enabled() ? "announce.pause" : "announce.resume"), (who, response) -> {
                Announcement now = entries.get(id);
                if (now != current) { lang.send(who, "panel.stale"); open(who); return; }
                if (!put(new Announcement(now.id(), now.text(), now.minutes(), now.world(), !now.enabled()))) lang.send(who, "announce.error-storage");
                open(who);
            }));
            buttons.add(new DialogButton(lang.component(player, "announce.send-now"), (who, response) -> {
                Announcement draft = draft(who, current, response.getText("text"), response.getText("minutes"), response.getText("world"));
                if (draft == null) return;
                String preview = draft.text() + " — " + (draft.world().isEmpty() ? lang.plain(who, "announce-worlds") : draft.world());
                plugin.core().dialogs().confirm(plugin.owner(), who, lang.ref("announce.send-now"), preview, () -> {
                    if (!saveDraft(who, current, draft)) return;
                    broadcast(draft);
                    lastSent.put(id, System.currentTimeMillis());
                    save();
                    open(who);
                }, () -> edit(who, id), p -> p.isOnline() && p.hasPermission("vystormchat.announce"));
            }));
            buttons.add(new DialogButton(lang.component(player, "announce.delete"), (who, response) ->
                    plugin.core().dialogs().confirm(plugin.owner(), who, lang.ref("announce.delete"),
                            lang.plain(who, "announce-delete-preview", "text", Formats.loose(current.text())),
                            () -> delete(who, current), () -> open(who), p -> p.isOnline() && p.hasPermission("vystormchat.announce"))));
        }
        plugin.core().dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, current == null ? "announce.title-new" : "announce.title-edit", "id", id),
                List.of(DialogBody.plainMessage(lang.component(player, "announce.help"), 320)), inputs, buttons,
                p -> p.isOnline() && p.hasPermission("vystormchat.announce"), () -> {}, lang.plain(player, "dialog.cancel"), 2));
    }

    private Announcement draft(Player who, Announcement current, String text, String interval, String audience) {
        Lang lang = lang();
        if (text == null || text.isBlank() || text.length() > MAX_TEXT) { lang.send(who, "announce.error-text"); return null; }
        int minutes;
        try { minutes = Integer.parseInt(Objects.requireNonNullElse(interval, "").strip()); } catch (NumberFormatException bad) { lang.send(who, "announce.error-minutes"); return null; }
        if (minutes < 1 || minutes > 10_080) { lang.send(who, "announce.error-minutes"); return null; }
        String world = Objects.requireNonNullElse(audience, "").strip();
        if (!world.isEmpty() && Bukkit.getWorld(world) == null) { lang.send(who, "announce.error-world", "world", world); return null; }
        return new Announcement(current == null ? nextId : current.id(), text.strip(), minutes, world, current == null || current.enabled());
    }

    private boolean saveDraft(Player who, Announcement current, Announcement draft) {
        if (!who.hasPermission("vystormchat.announce") || !enabled()) return false;
        if (current == null ? entries.containsKey(draft.id()) || entries.size() >= MAX : entries.get(current.id()) != current) {
            lang().send(who, "panel.stale");
            plugin.core().compat().platform().sendMessage(who, Component.text(draft.text() + " | " + draft.world() + " | " + draft.minutes()));
            if (current != null && entries.containsKey(current.id())) edit(who, current.id()); else open(who);
            return false;
        }
        if (!put(draft)) { lang().send(who, "announce.error-storage"); return false; }
        if (current == null) nextId++;
        return true;
    }

    private void delete(Player player, Announcement previewed) {
        if (!player.hasPermission("vystormchat.announce") || !enabled()) return;
        if (!entries.remove(previewed.id(), previewed)) lang().send(player, "panel.stale");
        else if (!save()) {
            entries.put(previewed.id(), previewed);
            lang().send(player, "announce.error-storage");
        } else {
            lastSent.remove(previewed.id());
            lang().send(player, "announce.deleted", "id", previewed.id());
        }
        open(player);
    }
}

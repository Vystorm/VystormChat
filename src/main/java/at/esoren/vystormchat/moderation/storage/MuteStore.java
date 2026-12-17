package at.esoren.vystormchat.moderation.storage;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Mutes with end time and reason, kept in {@code mutes.yml}. Thread-safe; saves run on the given executor. Server thread only for Bukkit operations. Snapshot reads may run on any thread. Internal, not API. */
public final class MuteStore {
    /** @param until end in epoch millis, 0 = until unmuted */
    public record Mute(UUID player, String name, long since, long until, String reason, String by, boolean checkExemption) {
        /** Internal, not API. */
        public Mute(UUID player, String name, long since, long until, String reason, String by) {
            this(player, name, since, until, reason, by, false);
        }
        /** Internal, not API. */
        public boolean permanent() { return until <= 0; }

        boolean active(long now) { return permanent() || now < until; }

        /** Internal, not API. */
        public long remaining(long now) { return permanent() ? -1 : Math.max(0, until - now); }
    }

    private final Path file;
    private final Logger log;
    private final Executor io;
    private volatile Map<UUID, Mute> mutes = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();
    /** Set when mutes.yml was unreadable: it is never written until the next restart. */
    private volatile boolean readOnly;
    /** mutes.enabled in config.yml: while off nobody counts as muted, the saved mutes stay untouched. */
    private volatile boolean enabled = true;

    private final AtomicFilesInterface files;

    /** Internal, not API. */
    public MuteStore(Path file, Logger log, Executor io, AtomicFilesInterface files) {
        this.file = file;
        this.files = files;
        this.log = log;
        this.io = io;
    }

    /** Reads the file (missing = no mutes, broken = kept as .corrupt-time, starts empty and is not saved until restart). Internal, not API. */
    public void load() {
        if (Files.notExists(file)) return;
        Map<UUID, Mute> loaded = new ConcurrentHashMap<>();
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
            ConfigurationSection section = yaml.getConfigurationSection("mutes");
            if (section == null && !yaml.getKeys(false).isEmpty()) throw new IOException("Missing mutes section");
            if (section == null) { mutes = loaded; audit = List.of(); readOnly = false; return; }
            long now = System.currentTimeMillis();
            for (String key : section.getKeys(false)) {
                ConfigurationSection entry = section.getConfigurationSection(key);
                if (entry == null) throw new IOException("Invalid mute entry");
                UUID id;
                try { id = UUID.fromString(key); } catch (IllegalArgumentException invalid) { throw new IOException("Invalid mute UUID", invalid); }
                Mute mute = new Mute(id, entry.getString("name", key), entry.getLong("since", now), entry.getLong("until", 0),
                        entry.getString("reason", ""), entry.getString("by", ""), entry.getBoolean("check-exemption", false));
                if (mute.active(now)) loaded.put(id, mute);
            }
            List<Audit> history = new ArrayList<>();
            for (var entry : yaml.getMapList("history")) {
                long at = ((Number) entry.get("at")).longValue();
                if (now - at < ReportStore.RETENTION) history.add(new Audit(UUID.fromString((String) entry.get("target")),
                        new ReportStore.Entry(at, UUID.fromString((String) entry.get("actor")), "outcome", (String) entry.get("text"))));
            }
            audit = List.copyOf(history);
            mutes = loaded;
            readOnly = false;
        } catch (Exception broken) {
            readOnly = true; // never save over the mutes, even when moving the file failed
            Path backup = file.resolveSibling(file.getFileName() + ".corrupt-backup");
            try { if (!Files.exists(backup)) Files.copy(file, backup); } catch (IOException moveFailed) { backup = file; }
            log.log(Level.SEVERE, "mutes.yml could not be read and was kept as " + backup.getFileName() + "; starting without mutes."
                    + " Repair mutes.yml and run /vchat reload to resume durable moderation changes.", broken);
        }
    }

    /** Internal, not API. */
    public boolean unavailable() { return readOnly; }

    /** Internal, not API. */
    public void reloadIfRepaired() {
        synchronized (writeLock) {
            if (readOnly && Files.isRegularFile(file)) load();
        }
    }

    /** Internal, not API. */
    public void enabled(boolean on) { enabled = on; }

    /** The active mute of a player, or null. Expired mutes are dropped on the way. Internal, not API. */
    public Mute active(UUID player, long now) {
        if (!enabled) return null;
        Mute mute = mutes.get(player);
        if (mute == null) return null;
        if (mute.active(now)) return mute;
        if (mutes.remove(player, mute)) save();
        return null;
    }

    /** Internal, not API. */
    public Mute active(org.bukkit.entity.Player player, long now) {
        Mute mute = active(player.getUniqueId(), now);
        return mute != null && mute.checkExemption() && player.hasPermission("vystormchat.mute.exempt") ? null : mute;
    }

    /** Internal, not API. */
    public void mute(Mute mute) {
        synchronized (writeLock) { mutes.put(mute.player(), mute); }
        save();
    }

    /** Returns the removed mute or null. Internal, not API. */
    public Mute unmute(UUID player) {
        Mute removed;
        synchronized (writeLock) { removed = mutes.remove(player); }
        if (removed != null) save();
        return removed;
    }

    /** Active mutes, ending soonest first, permanent ones last. Internal, not API. */
    public List<Mute> list(long now) {
        List<Mute> list = new ArrayList<>();
        for (Mute mute : mutes.values()) if (mute.active(now)) list.add(mute);
        list.sort(Comparator.comparingLong((Mute mute) -> mute.permanent() ? Long.MAX_VALUE : mute.until()).thenComparing(Mute::name));
        return list;
    }

    private record Audit(UUID target, ReportStore.Entry entry) {}
    private volatile List<Audit> audit = List.of();

    /** Internal, not API. */
    public List<ReportStore.Entry> timeline(ReportStore.Report report) {
        var entries = new ArrayList<>(report.history());
        for (Audit change : audit) if (change.target().equals(report.target())) entries.add(change.entry());
        entries.sort(Comparator.comparingLong(ReportStore.Entry::at));
        return entries;
    }

    /** Internal, not API. */
    public String toYaml() {
        return toYaml(mutes, audit);
    }

    private String toYaml(Map<UUID, Mute> values, List<Audit> history) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.createSection("mutes");
        if (!history.isEmpty()) yaml.set("history", history.stream().map(a -> Map.of("target", a.target().toString(),
                "actor", a.entry().actor().toString(), "at", a.entry().at(), "text", a.entry().text())).toList());
        for (Mute mute : values.values()) {
            String path = "mutes." + mute.player();
            yaml.set(path + ".name", mute.name());
            yaml.set(path + ".since", mute.since());
            yaml.set(path + ".until", mute.until());
            yaml.set(path + ".reason", mute.reason());
            if (mute.checkExemption()) yaml.set(path + ".check-exemption", true);
            yaml.set(path + ".by", mute.by());
        }
        return yaml.saveToString();
    }

    /** Administrative changes must reach disk before a successful moderation message is sent. Internal, not API. */
    public boolean changeDurably(UUID player, Mute replacement) {
        return changeDurably(player, replacement, null);
    }

    /** Internal, not API. */
    public boolean changeDurably(UUID player, Mute replacement, ReportStore.Entry entry) {
        synchronized (writeLock) {
            if (readOnly) return false;
            Map<UUID, Mute> next = new java.util.HashMap<>(mutes);
            if (replacement == null) next.remove(player); else next.put(player, replacement);
            long now = System.currentTimeMillis();
            var history = new ArrayList<>(audit);
            history.removeIf(a -> now - a.entry().at() >= ReportStore.RETENTION);
            if (entry != null) history.add(new Audit(player, entry));
            try { files.write(file, toYaml(next, history).getBytes(StandardCharsets.UTF_8)); }
            catch (IOException failed) { log.log(Level.WARNING, "Could not save moderation change", failed); return false; }
            audit = List.copyOf(history);
            if (replacement == null) mutes.remove(player); else mutes.put(player, replacement);
            return true;
        }
    }

    /** Writes the current state in the background; writes never overlap. */
    void save() {
        io.execute(this::saveNow);
    }

    /** Internal, not API. */
    public void saveNow() {
        if (readOnly) return;
        synchronized (writeLock) {
            try {
                files.write(file, toYaml().getBytes(StandardCharsets.UTF_8));
            } catch (IOException failed) {
                log.log(Level.WARNING, "Could not save mutes.yml", failed);
            }
        }
    }
}

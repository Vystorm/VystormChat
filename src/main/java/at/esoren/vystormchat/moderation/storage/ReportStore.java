package at.esoren.vystormchat.moderation.storage;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

/** Reports are allegations, never automatic punishment. Snapshots become visible only after durable writes. Server thread only. Internal, not API. */
public final class ReportStore {
    /** Internal, not API. */
    public static final long RETENTION = 30L * 24 * 60 * 60_000;
    /** Internal, not API. */
    public record Entry(long at, UUID actor, String kind, String text) {}
    /** Internal, not API. */
    public record Report(UUID id, UUID reporter, String reporterName, UUID target, String targetName,
                  String reason, long created, boolean closed, List<Entry> history) {
        /** Internal, not API. */
        public Report {
            history = List.copyOf(history);
        }
        /** Internal, not API. */
        public long lastActivity() {
            return history.stream().mapToLong(Entry::at).max().orElse(created);
        }
        /** Internal, not API. */
        public boolean open(long now) { return !closed && now - lastActivity() < RETENTION; }
    }
    /** Internal, not API. */
    public enum Result { SAVED, INVALID, LIMITED, FULL, COOLDOWN, PERSONAL_LIMIT, MISSING, UNAVAILABLE }
    private final Path file;
    private final Logger log;
    private Map<UUID, Report> reports = Map.of();
    private boolean readOnly;
    private final AtomicFilesInterface files;

    /** Internal, not API. */
    public ReportStore(Path file, Logger log, AtomicFilesInterface files) {
        this.file = file;
        this.files = files;
        this.log = log;
        load();
    }
    /** Internal, not API. */
    public List<Report> list(long now) {
        return reports.values().stream().sorted(Comparator.comparing((Report r) -> !r.open(now)).thenComparing(Report::created, Comparator.reverseOrder())).toList();
    }
    /** Internal, not API. */
    public Report get(UUID id) { return reports.get(id); }
    /** Internal, not API. */
    public static boolean valid(String text, int max) {
        return text != null && !text.isBlank() && text.codePointCount(0, text.length()) <= max && text.codePoints().noneMatch(c -> Character.isISOControl(c) || c == 0x00a7 || c == 0x2028 || c == 0x2029);
    }
    /** Internal, not API. */
    public long reporterWait(UUID id, long now) {
        long latest = Long.MIN_VALUE;
        for (Report r : reports.values()) if (r.reporter().equals(id)) {
            latest = Math.max(latest, r.created());
            for (Entry e : r.history()) if (e.kind().equals("evidence")) latest = Math.max(latest, e.at());
        }
        return latest == Long.MIN_VALUE ? 0 : Math.max(0, 60_000 - (now - latest));
    }

    /** Internal, not API. */
    public Result submit(UUID reporter, String reporterName, UUID target, String targetName, String reason, long now) {
        if (reporter == null || target == null || reporter.equals(target) || !valid(reporterName, 64) || !valid(targetName, 64) || !valid(reason, 500)) return Result.INVALID;
        if (readOnly) return Result.UNAVAILABLE;
        if (reporterWait(reporter, now) > 0) return Result.COOLDOWN;
        for (Report r : reports.values()) {
            if (r.reporter().equals(reporter) && r.target().equals(target) && r.open(now))
                return update(r.id(), reporter, "evidence", reason, now);
        }
        Map<UUID, Report> next = new LinkedHashMap<>(reports);
        for (Report r : reports.values()) {
            if (!r.open(now) && (now - r.lastActivity() > RETENTION * 2 || next.size() >= 1000)) {
                if (!archive(r)) return Result.UNAVAILABLE;
                next.remove(r.id());
            }
        }
        if (next.size() >= 1000) return Result.FULL;
        if (next.values().stream().filter(r -> r.reporter().equals(reporter) && r.open(now)).count() >= 10) return Result.PERSONAL_LIMIT;
        UUID id = UUID.randomUUID();
        next.put(id, new Report(id, reporter, reporterName, target, targetName, reason.strip(), now, false, List.of()));
        return persist(next);
    }
    /** Internal, not API. */
    public Result update(UUID id, UUID actor, String kind, String text, long now) {
        if (readOnly) return Result.UNAVAILABLE;
        Report r = get(id);
        if (r == null) return Result.MISSING;
        if (actor == null || !Set.of("evidence", "outcome", "note", "resolve", "reopen", "mute-request", "unmute-request").contains(kind) || !valid(text, 500)) return Result.INVALID;
        List<Entry> history = new ArrayList<>(r.history());
        if (history.size() >= 100) {
            if (!archive(r)) return Result.UNAVAILABLE;
            history.clear();
        }
        history.add(new Entry(now, actor, kind, text.strip()));
        Map<UUID, Report> next = new LinkedHashMap<>(reports);
        next.put(id, new Report(r.id(), r.reporter(), r.reporterName(), r.target(), r.targetName(), r.reason(), r.created(), kind.equals("resolve") || !kind.equals("reopen") && r.closed(), history));
        return persist(next);
    }
    private static void serialize(YamlConfiguration y, Report r) {
        String p = "reports." + r.id();
        y.set(p + ".reporter", r.reporter().toString());
        y.set(p + ".reporter-name", r.reporterName());
        y.set(p + ".target", r.target().toString());
        y.set(p + ".target-name", r.targetName());
        y.set(p + ".reason", r.reason());
        y.set(p + ".created", r.created());
        y.set(p + ".closed", r.closed());
        y.set(p + ".history", r.history().stream().map(e -> Map.of("at", e.at(), "actor", e.actor().toString(), "kind", e.kind(), "text", e.text())).toList());
    }

    private boolean archive(Report r) {
        var y = new YamlConfiguration();
        y.set("schema", 1);
        serialize(y, r);
        try {
            var directory = file.resolveSibling("report-archive").resolve(r.id().toString());
            Files.createDirectories(directory);
            // Content-derived names keep retries idempotent even when writing the live file failed.
            byte[] data = y.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            files.write(directory.resolve(r.lastActivity() + "-" + UUID.nameUUIDFromBytes(data) + ".yml"), data);
            return true;
        } catch (Exception failure) {
            log.warning("Could not archive chat report " + r.id() + ": " + failure.getMessage());
            return false;
        }
    }

    private Result persist(Map<UUID, Report> next) {
        if (readOnly) return Result.UNAVAILABLE;
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.set("schema", 1);
            y.createSection("reports");
            for (Report r : next.values()) serialize(y, r);
            files.write(file, y);
            reports = Map.copyOf(next);
            return Result.SAVED;
        } catch (Exception failure) {
            log.warning("Could not save chat reports: " + failure.getMessage());
            return Result.UNAVAILABLE;
        }
    }
    /** Internal, not API. */
    public boolean unavailable() { return readOnly; }

    /** Internal, not API. */
    public void reloadIfRepaired() {
        if (readOnly && Files.isRegularFile(file)) load();
    }

    private void load() {
        if (!Files.exists(file)) return;
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.load(file.toFile());
            var all = y.getConfigurationSection("reports");
            if (y.getInt("schema") != 1 || all == null || all.getKeys(false).size() > 1000) throw new IllegalArgumentException("Invalid report data");
            Map<UUID, Report> loaded = new LinkedHashMap<>();
            for (String key : all.getKeys(false)) {
                var s = all.getConfigurationSection(key);
                if (s == null || !s.isLong("created") && !s.isInt("created") || !s.isBoolean("closed")) throw new IllegalArgumentException("Invalid report");
                UUID id = UUID.fromString(key), reporter = UUID.fromString(s.getString("reporter", "")), target = UUID.fromString(s.getString("target", ""));
                String reporterName = s.getString("reporter-name"), targetName = s.getString("target-name"), reason = s.getString("reason");
                if (!valid(reporterName, 64) || !valid(targetName, 64) || !valid(reason, 500) || s.getLong("created") < 0 || !(s.get("history") instanceof List<?> raw) || raw.size() > 100) throw new IllegalArgumentException("Invalid report metadata");
                List<Entry> history = new ArrayList<>();
                for (Object value : raw) {
                    if (!(value instanceof Map<?, ?> e) || !(e.get("at") instanceof Number at) || !(e.get("text") instanceof String text) || !valid(text, 500) || !(e.get("kind") instanceof String kind) || !Set.of("evidence", "outcome", "note", "resolve", "reopen", "mute-request", "unmute-request").contains(kind)) throw new IllegalArgumentException("Invalid report history");
                    history.add(new Entry(at.longValue(), UUID.fromString(Objects.toString(e.get("actor"))), kind, text));
                }
                loaded.put(id, new Report(id, reporter, reporterName, target, targetName, reason, s.getLong("created"), s.getBoolean("closed"), history));
            }
            reports = Map.copyOf(loaded);
            readOnly = false;
        } catch (Exception failure) {
            readOnly = true;
            log.warning("Chat report data retained; reports are read-only: " + failure.getMessage());
        }
    }
}

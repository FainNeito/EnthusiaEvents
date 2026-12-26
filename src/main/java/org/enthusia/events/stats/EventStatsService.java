package org.enthusia.events.stats;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.event.EventType;
import org.enthusia.events.infrastructure.AtomicFiles;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@SuppressWarnings("PMD.UseConcurrentHashMap")
public final class EventStatsService {

    private final EnthusiaEventsPlugin plugin;
    private final File file;
    private final Map<UUID, PlayerEventStats> stats = new HashMap<>();
    private BukkitTask pendingSave;
    private boolean writeBlocked;

    public EventStatsService(EnthusiaEventsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stats.yml");
        load();
    }

    public PlayerEventStats stats(UUID uuid) {
        return stats.computeIfAbsent(uuid, ignored -> new PlayerEventStats());
    }

    public void recordParticipation(UUID uuid, EventType type) {
        stats(uuid).recordParticipation(type);
        saveIfConfigured();
    }

    public void recordWin(UUID uuid, EventType type) {
        stats(uuid).recordWin(type);
        saveIfConfigured();
    }

    public void recordLoss(UUID uuid, EventType type) {
        stats(uuid).recordLoss(type);
        saveIfConfigured();
    }

    public List<Map.Entry<UUID, PlayerEventStats>> topWins(int limit) {
        return stats.entrySet().stream()
                .sorted(Comparator.comparingInt(entry -> -entry.getValue().wins()))
                .limit(limit)
                .collect(Collectors.toList());
    }

    public Map<UUID, PlayerEventStats> allStats() {
        return Map.copyOf(stats);
    }

    public void sendSummary(Player player) {
        PlayerEventStats value = stats(player.getUniqueId());
        plugin.messages().send(player, "stats-header", Map.of(
                "played", String.valueOf(value.eventsPlayed()),
                "wins", String.valueOf(value.wins()),
                "losses", String.valueOf(value.losses())
        ));
    }

    public void save() {
        if (pendingSave != null) {
            pendingSave.cancel();
            pendingSave = null;
        }
        writeFile();
    }

    private void writeFile() {
        if (writeBlocked) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, PlayerEventStats> entry : stats.entrySet()) {
            String base = "players." + entry.getKey();
            PlayerEventStats value = entry.getValue();
            yaml.set(base + ".events-played", value.eventsPlayed());
            yaml.set(base + ".wins", value.wins());
            yaml.set(base + ".losses", value.losses());
            yaml.set(base + ".win-streak", value.winStreak());
            yaml.set(base + ".best-streak", value.bestStreak());
            for (EventType type : EventType.values()) {
                yaml.set(base + ".per-event." + type.name() + ".played", value.playedByEvent().getOrDefault(type, 0));
                yaml.set(base + ".per-event." + type.name() + ".wins", value.winsByEvent().getOrDefault(type, 0));
                yaml.set(base + ".per-event." + type.name() + ".losses", value.lossesByEvent().getOrDefault(type, 0));
            }
        }
        try {
            AtomicFiles.replace(file.toPath(), yaml.saveToString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to save stats.yml: " + e.getMessage());
        }
    }

    private void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException failure) {
            plugin.getLogger().warning("stats.yml is unreadable: " + failure.getMessage());
            preserveUnreadableFile();
            return;
        }
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players != null && !loadPlayers(players)) {
            preserveUnreadableFile();
        }
    }

    /** Saving rewrites the whole file, so keep a copy of anything that could not be read. */
    private void preserveUnreadableFile() {
        Path backup = file.toPath().resolveSibling(file.getName() + ".bad-" + System.currentTimeMillis());
        try {
            Files.copy(file.toPath(), backup);
            plugin.getLogger().warning("Kept the original stats.yml as " + backup.getFileName() + ".");
            writeFile();
        } catch (IOException failure) {
            writeBlocked = true;
            plugin.getLogger().severe("Could not back up stats.yml, so stats will not be saved until it is repaired: "
                    + failure.getMessage());
        }
    }

    private boolean loadPlayers(ConfigurationSection players) {
        boolean complete = true;
        for (String key : players.getKeys(false)) {
            ConfigurationSection section = players.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException invalid) {
                plugin.getLogger().warning("Skipped stats.yml entry with an invalid player id: " + key);
                complete = false;
                continue;
            }
            PlayerEventStats value = new PlayerEventStats();
            value.loadTotals(
                    section.getInt("events-played"),
                    section.getInt("wins"),
                    section.getInt("losses"),
                    section.getInt("win-streak"),
                    section.getInt("best-streak")
            );
            stats.put(uuid, value);

            ConfigurationSection perEvent = section.getConfigurationSection("per-event");
            if (perEvent == null) {
                continue;
            }
            for (String eventKey : perEvent.getKeys(false)) {
                EventType type;
                try {
                    type = EventType.parse(eventKey);
                } catch (IllegalArgumentException unknown) {
                    plugin.getLogger().warning("Skipped unknown event type in stats.yml: " + eventKey);
                    complete = false;
                    continue;
                }
                ConfigurationSection eventSection = perEvent.getConfigurationSection(eventKey);
                if (eventSection == null) {
                    continue;
                }
                value.loadPerEvent(
                        type,
                        eventSection.getInt("played"),
                        eventSection.getInt("wins"),
                        eventSection.getInt("losses")
                );
            }
        }
        return complete;
    }

    private void saveIfConfigured() {
        if (!plugin.getConfig().getBoolean("stats.save-on-change", true) || pendingSave != null) {
            return;
        }
        pendingSave = plugin.getServer().getScheduler().runTask(plugin, () -> {
            pendingSave = null;
            writeFile();
        });
    }
}

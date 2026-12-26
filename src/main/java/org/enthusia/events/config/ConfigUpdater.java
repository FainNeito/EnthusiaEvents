package org.enthusia.events.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class ConfigUpdater {

    private ConfigUpdater() {
    }

    private static final String LEGACY_DEFAULTS_MIGRATED = "internal.legacy-defaults-migrated";

    /**
     * Replaces two outdated shipped defaults once per install. The marker keeps
     * later starts from overwriting an owner who chooses those values on purpose.
     */
    public static boolean migrateLegacyDefaults(ConfigurationSection config) {
        if (config.getBoolean(LEGACY_DEFAULTS_MIGRATED, false)) {
            return false;
        }
        if (config.getDouble("economy.manual-start-cost", 150.0D) == 1000.0D) {
            config.set("economy.manual-start-cost", 150.0D);
        }
        if (config.getInt("schedule.vote-phase-seconds", 60) == 30) {
            config.set("schedule.vote-phase-seconds", 60);
        }
        config.set(LEGACY_DEFAULTS_MIGRATED, true);
        return true;
    }

    public static void mergeDefaults(JavaPlugin plugin, String resourceName) {
        File file = new File(plugin.getDataFolder(), resourceName);
        if (!file.exists()) {
            plugin.saveResource(resourceName, false);
            return;
        }

        InputStream stream = plugin.getResource(resourceName);
        if (stream == null) {
            return;
        }

        YamlConfiguration current = YamlConfiguration.loadConfiguration(file);
        YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                new InputStreamReader(stream, StandardCharsets.UTF_8)
        );

        boolean changed = mergeSection(current, defaults);
        if (!changed) {
            return;
        }

        try {
            current.save(file);
            plugin.getLogger().info("Updated missing defaults in " + resourceName + ".");
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to update " + resourceName + ": " + e.getMessage());
        }
    }

    private static boolean mergeSection(ConfigurationSection target, ConfigurationSection defaults) {
        boolean changed = false;
        for (String key : defaults.getKeys(false)) {
            Object defaultValue = defaults.get(key);
            if (defaultValue instanceof ConfigurationSection defaultSection) {
                ConfigurationSection targetSection = target.getConfigurationSection(key);
                if (targetSection == null) {
                    if (target.contains(key)) {
                        // The install already stores a scalar here (e.g. a
                        // legacy string location, audit H2). Never clobber a
                        // stored value with an empty default section; the
                        // owning code migrates or reads the scalar itself.
                        continue;
                    }
                    targetSection = target.createSection(key);
                    changed = true;
                }
                changed |= mergeSection(targetSection, defaultSection);
            } else if (!target.contains(key)) {
                target.set(key, defaultValue);
                changed = true;
            }
        }
        return changed;
    }
}

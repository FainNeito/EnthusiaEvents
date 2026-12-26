package org.enthusia.events.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigUpdaterTest {

    @Test
    void legacyDefaultsAreReplacedOnceAndThenLeftToTheOwner() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("economy.manual-start-cost", 1000.0D);
        config.set("schedule.vote-phase-seconds", 30);

        assertTrue(ConfigUpdater.migrateLegacyDefaults(config));
        assertEquals(150.0D, config.getDouble("economy.manual-start-cost"));
        assertEquals(60, config.getInt("schedule.vote-phase-seconds"));

        config.set("economy.manual-start-cost", 1000.0D);
        config.set("schedule.vote-phase-seconds", 30);
        assertFalse(ConfigUpdater.migrateLegacyDefaults(config));
        assertEquals(1000.0D, config.getDouble("economy.manual-start-cost"));
        assertEquals(30, config.getInt("schedule.vote-phase-seconds"));
    }
}

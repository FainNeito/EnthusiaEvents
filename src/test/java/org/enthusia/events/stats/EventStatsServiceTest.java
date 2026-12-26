package org.enthusia.events.stats;

import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.event.EventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EventStatsServiceTest {

    @TempDir
    private Path dataFolder;
    private EnthusiaEventsPlugin plugin;

    @BeforeEach
    void setUp() {
        plugin = mock(EnthusiaEventsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
    }

    @Test
    void unknownEntriesAreSkippedAndTheOriginalIsKept() throws IOException {
        UUID player = UUID.randomUUID();
        String original = """
                players:
                  not-a-player:
                    wins: 9
                  %s:
                    wins: 3
                    per-event:
                      REMOVED_EVENT:
                        wins: 1
                      SKYWARS:
                        wins: 2
                """.formatted(player);
        Files.writeString(dataFolder.resolve("stats.yml"), original);

        EventStatsService service = new EventStatsService(plugin);

        assertEquals(3, service.stats(player).wins());
        assertEquals(2, service.stats(player).winsByEvent().get(EventType.SKYWARS));
        assertEquals(List.of(original), backups());
        new EventStatsService(plugin);
        assertEquals(1, backups().size());
    }

    @Test
    void brokenYamlIsKeptBeforeNewStatsReplaceIt() throws IOException {
        Files.writeString(dataFolder.resolve("stats.yml"), "players: [broken");

        EventStatsService service = new EventStatsService(plugin);
        service.stats(UUID.randomUUID());
        service.save();

        assertEquals(List.of("players: [broken"), backups());
        assertFalse(Files.readString(dataFolder.resolve("stats.yml")).contains("broken"));
    }

    @Test
    void cleanFilesAreNotBackedUp() throws IOException {
        EventStatsService service = new EventStatsService(plugin);
        service.stats(UUID.randomUUID());
        service.save();

        new EventStatsService(plugin);

        assertTrue(backups().isEmpty());
    }

    private List<String> backups() throws IOException {
        try (var files = Files.list(dataFolder)) {
            List<Path> found = files.filter(file -> file.getFileName().toString().contains(".bad-")).toList();
            List<String> contents = new java.util.ArrayList<>();
            for (Path file : found) {
                contents.add(Files.readString(file));
            }
            return contents;
        }
    }
}

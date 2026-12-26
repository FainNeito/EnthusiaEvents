package org.enthusia.events.event;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A flag must stay playable after its carrier leaves the event. */
// Test-only inspection of legacy private state; do not widen the production API for fixtures.
@SuppressWarnings({"PMD.AvoidAccessibilityAlteration", "unchecked"})
class CaptureTheFlagDepartureTest {

    private static final int FLOOR_Y = 60;

    private final UUID carrierId = UUID.randomUUID();
    @TempDir
    File dataFolder;
    private EventGameplayListener listener;
    private Player carrier;
    private World world;

    @BeforeEach
    void setUp() throws Exception {
        EventManager manager = mock(EventManager.class);
        EnthusiaEventsPlugin plugin = mock(EnthusiaEventsPlugin.class);
        when(plugin.getName()).thenReturn("EnthusiaEvents");
        when(plugin.namespace()).thenReturn("enthusiaevents");
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            listener = new EventGameplayListener(plugin, manager);
        }
        EventMap map = mock(EventMap.class);
        when(map.region()).thenReturn(new CuboidRegion("world", 0, 50, 0, 100, 100, 100));
        EventSession session = new EventSession(new EventDefinition(
                EventType.CAPTURE_THE_FLAG, "Test", Material.STICK, "", false, false, false), EventPhase.ACTIVE);
        session.selectedMap(map);
        when(manager.session()).thenReturn(session);
        world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(world.getMaxHeight()).thenReturn(320);
        carrier = mock(Player.class);
        when(carrier.getUniqueId()).thenReturn(carrierId);
        ((Map<UUID, String>) get("ctfCarriers")).put(carrierId, "red");
    }

    @Test
    void departingCarrierDropsTheFlagWhereTheyStood() throws Exception {
        floor(true);
        when(carrier.getLocation()).thenReturn(new Location(world, 10.5, 65, 10.5));

        departCarrier();

        assertTrue(((Map<UUID, String>) get("ctfCarriers")).isEmpty());
        Location dropped = ((Map<String, Location>) get("ctfDroppedFlags")).get("red");
        assertEquals(FLOOR_Y + 1.0D, dropped.getY());
    }

    @Test
    void flagReturnsHomeWhenTheCarrierLeavesOverTheVoid() throws Exception {
        floor(false);
        when(carrier.getLocation()).thenReturn(new Location(world, 10.5, 20, 10.5));

        departCarrier();

        assertTrue(((Map<UUID, String>) get("ctfCarriers")).isEmpty());
        assertTrue(((Map<String, Location>) get("ctfDroppedFlags")).isEmpty());
    }

    /** Clearing the carrier's glow needs a real server registry; the flag is settled before that. */
    private void departCarrier() {
        try {
            listener.handleCapturePlayerDeparture(carrier);
        } catch (LinkageError registryUnavailable) {
            verify(carrier).setGlowing(false);
        }
    }

    private void floor(boolean present) {
        Block air = block(true, 0);
        Block ground = block(!present, FLOOR_Y);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(air);
        when(world.getBlockAt(anyInt(), eq(FLOOR_Y), anyInt())).thenReturn(ground);
    }

    private Block block(boolean isAir, int y) {
        Material material = mock(Material.class);
        when(material.isAir()).thenReturn(isAir);
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(material);
        when(block.getLocation()).thenReturn(new Location(world, 10, y, 10));
        return block;
    }

    private Object get(String name) throws Exception {
        var field = EventGameplayListener.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(listener);
    }
}

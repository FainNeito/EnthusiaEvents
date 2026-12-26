package org.enthusia.events.event;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.config.Messages;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Hub protection stays near the hub, and event players cannot teleport out with event items. */
// Test-only inspection of legacy private state; do not widen the production API for fixtures.
@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
class EventAreaRestrictionTest {

    private static final CuboidRegion HUB_REGION = new CuboidRegion("world", 0, 60, 0, 20, 80, 20);
    private static final CuboidRegion ARENA = new CuboidRegion("world", 1000, 0, 1000, 1100, 100, 1100);

    private EnthusiaEventsPlugin plugin;
    private EventManager manager;
    private World world;
    private Player player;
    private EventRestrictionsListener restrictions;
    private EventSessionHardeningListener protection;

    @BeforeEach
    void setUp() {
        plugin = mock(EnthusiaEventsPlugin.class);
        YamlConfiguration config = new YamlConfiguration();
        config.set("restrictions.blocked-commands", List.of("home"));
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.messages()).thenReturn(mock(Messages.class));
        manager = spy(new EventManager(plugin, null, mock(PlayerSnapshotService.class), null, null, null, null, null, null));
        world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(world.getUID()).thenReturn(new UUID(0L, 1L));
        doReturn(at(10, 65, 10)).when(manager).waitingHubLocation();
        doReturn(null).when(manager).trophyRoomLocation();
        doReturn(null).when(manager).waitingHubRegion();
        doReturn(null).when(manager).trophyRoomRegion();
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        restrictions = new EventRestrictionsListener(plugin, manager, mock(MapSetupService.class));
        protection = new EventSessionHardeningListener(plugin, manager);
    }

    @Test
    void hubProtectionStopsAtTheConfiguredRegion() {
        doReturn(HUB_REGION).when(manager).waitingHubRegion();

        assertTrue(damageIsBlockedAt(at(10, 65, 10)));
        assertFalse(damageIsBlockedAt(at(30, 65, 10)));
        assertFalse(damageIsBlockedAt(at(10_000, 65, 10_000)));
    }

    @Test
    void hubWithoutRegionProtectsItsSurroundingsButNotTheWorld() {
        assertTrue(damageIsBlockedAt(at(30, 65, 10)));
        assertFalse(damageIsBlockedAt(at(10_000, 65, 10_000)));
    }

    @Test
    void onlyThePluginsOwnDestinationEscapesTheArena() throws Exception {
        activeSession();
        Location spectatorSpawn = at(500, 70, 500);
        allowTeleport(spectatorSpawn);

        assertFalse(teleport(spectatorSpawn).isCancelled());
        assertTrue(teleport(at(0, 70, 0)).isCancelled());
        assertFalse(teleport(at(1050, 70, 1050)).isCancelled());
    }

    @Test
    void waitingPlayersCannotTeleportAwayWhenNoHubRegionIsSet() throws Exception {
        session(EventPhase.JOIN);

        assertTrue(teleport(at(500, 70, 500)).isCancelled());
        assertFalse(teleport(at(12, 65, 10)).isCancelled());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/home", "/enthusiateleport:home base", "/HOME"})
    void blockedCommandsAlsoMatchTheirNamespacedForm(String message) throws Exception {
        activeSession();
        PlayerCommandPreprocessEvent event = command(message);
        restrictions.onCommand(event);
        verify(event).setCancelled(true);
    }

    @Test
    void otherCommandsStayAvailable() throws Exception {
        activeSession();
        PlayerCommandPreprocessEvent event = command("/event leave");
        restrictions.onCommand(event);
        verify(event, never()).setCancelled(true);
    }

    private PlayerCommandPreprocessEvent command(String message) {
        PlayerCommandPreprocessEvent event = mock(PlayerCommandPreprocessEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getMessage()).thenReturn(message);
        return event;
    }

    private boolean damageIsBlockedAt(Location location) {
        when(player.getLocation()).thenReturn(location);
        EntityDamageEvent event = mock(EntityDamageEvent.class);
        when(event.getEntity()).thenReturn(player);
        boolean[] cancelled = {false};
        doAnswer(call -> cancelled[0] = call.getArgument(0)).when(event).setCancelled(true);
        protection.onProtectedDamage(event);
        return cancelled[0];
    }

    private PlayerTeleportEvent teleport(Location to) {
        PlayerTeleportEvent event = new PlayerTeleportEvent(player, at(1050, 70, 1050), to,
                PlayerTeleportEvent.TeleportCause.PLUGIN);
        restrictions.onTeleport(event);
        return event;
    }

    private void allowTeleport(Location destination) throws Exception {
        var method = EventManager.class.getDeclaredMethod("allowTeleport", UUID.class, Location.class);
        method.setAccessible(true);
        method.invoke(manager, player.getUniqueId(), destination);
    }

    private void activeSession() throws Exception {
        EventMap map = mock(EventMap.class);
        when(map.region()).thenReturn(ARENA);
        session(EventPhase.ACTIVE).selectedMap(map);
    }

    private EventSession session(EventPhase phase) throws Exception {
        EventSession session = new EventSession(
                new EventDefinition(EventType.FIGHT_FFA, "Test", Material.STICK, "", false, false, false), phase);
        session.participants().add(player.getUniqueId());
        var field = EventManager.class.getDeclaredField("session");
        field.setAccessible(true);
        field.set(manager, session);
        return session;
    }

    private Location at(double x, double y, double z) {
        return new Location(world, x, y, z);
    }
}

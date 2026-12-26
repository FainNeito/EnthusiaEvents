package org.enthusia.events.event;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.config.EventConfigService;
import org.enthusia.events.config.Messages;
import org.enthusia.events.kit.EventKitService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Votes, start fees, queueing, match clocks and prizes across an event's life. */
// Test-only inspection of legacy private state; do not widen the production API for fixtures.
@SuppressWarnings({"PMD.AvoidAccessibilityAlteration", "unchecked"})
class EventLifecycleRulesTest {

    private static final double COST = 150.0D;
    private static final double REWARD = 100.0D;

    private MockedStatic<Bukkit> bukkit;
    private BukkitScheduler scheduler;
    private EnthusiaEventsPlugin plugin;
    private Economy economy;
    private MapSetupService maps;
    private PlayerSnapshotService snapshots;
    private EventManager manager;

    @BeforeEach
    void setUp() {
        plugin = mock(EnthusiaEventsPlugin.class);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.isEnabled()).thenReturn(true);
        Messages messages = mock(Messages.class);
        when(messages.format(anyString(), any())).thenReturn("text");
        when(messages.get(anyString())).thenReturn("text");
        when(messages.prefix()).thenReturn("");
        when(plugin.messages()).thenReturn(messages);
        economy = mock(Economy.class);
        when(economy.has(any(OfflinePlayer.class), anyDouble())).thenReturn(true);
        when(economy.hasAccount(any(OfflinePlayer.class))).thenReturn(true);
        when(economy.depositPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(REWARD, REWARD, EconomyResponse.ResponseType.SUCCESS, ""));
        EventConfigService settings = mock(EventConfigService.class);
        when(settings.winnerReward(any(), anyDouble())).thenReturn(REWARD);
        when(settings.activePhaseSeconds(any(), anyLong())).thenReturn(300L);
        maps = mock(MapSetupService.class);
        snapshots = mock(PlayerSnapshotService.class);
        manager = spy(new EventManager(plugin, null, snapshots, null, economy, maps, settings,
                mock(EventKitService.class), null));
        doNothing().when(manager).emergencyCleanupPlayer(any(), anyBoolean());
        scheduler = mock(BukkitScheduler.class);
        when(scheduler.runTaskLater(any(), any(Runnable.class), anyLong())).thenReturn(mock(BukkitTask.class));
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    @Test
    void relogsCannotStackVotes() throws Exception {
        EventSession session = session(EventType.SKYWARS, EventPhase.VOTE);
        session.votes().put(EventType.SKYWARS, 0);
        Player voter = player();

        for (int relog = 0; relog < 5; relog++) {
            manager.castVote(voter, EventType.SKYWARS);
            manager.handleQuit(voter);
        }

        assertEquals(0, session.votes().get(EventType.SKYWARS));
        assertNull(manager.playerVote(voter.getUniqueId()));
    }

    @Test
    void rejectedChargeDoesNotStartTheEvent() {
        EventDefinition definition = definition(EventType.SKYWARS);
        when(maps.usableMapsFor(EventType.SKYWARS)).thenReturn(List.of(mock(EventMap.class)));
        Player starter = player();
        when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(COST, 0, EconomyResponse.ResponseType.FAILURE, "locked"));

        assertFalse(manager.startManualVote(starter, definition, false));

        verify(economy).withdrawPlayer(eq((OfflinePlayer) starter), anyDouble());
        assertFalse(manager.hasSession());
    }

    @Test
    void removingSomeoneOutsideTheEventLeavesTheirInventoryAlone() throws Exception {
        session(EventType.SKYWARS, EventPhase.ACTIVE);

        assertFalse(manager.leave(player()));

        verify(snapshots, never()).restore(any(), anyBoolean());
        verify(manager, never()).emergencyCleanupPlayer(any(), anyBoolean());
    }

    @Test
    void queuedEventIsScheduledAfterAStop() throws Exception {
        session(EventType.SKYWARS, EventPhase.JOIN);
        manager.queue(definition(EventType.SPLEEF));

        manager.stop("admin");

        assertNull(manager.queuedNext());
        verify(scheduler).runTaskLater(any(), any(Runnable.class), eq(600L));
    }

    @Test
    void queuedEventIsScheduledAfterTooFewPlayersJoin() throws Exception {
        session(EventType.SKYWARS, EventPhase.JOIN);
        manager.queue(definition(EventType.SPLEEF));

        invoke("cancelForNotEnoughPlayers");

        assertNull(manager.queuedNext());
        verify(scheduler).runTaskLater(any(), any(Runnable.class), eq(600L));
    }

    @Test
    void shutdownNeitherSchedulesNorDropsTheQueue() throws Exception {
        session(EventType.SKYWARS, EventPhase.JOIN);
        manager.queue(definition(EventType.SPLEEF));
        when(plugin.isEnabled()).thenReturn(false);

        manager.stop("shutdown");

        assertNotNull(manager.queuedNext());
        verify(scheduler, never()).runTaskLater(any(), any(Runnable.class), anyLong());
    }

    @Test
    void timedOutMatchEliminatesBothSidesAndTheBracketContinues() throws Exception {
        Player first = player();
        Player second = player();
        Player waiting = player();
        EventSession session = session(EventType.SUMO_1V1, EventPhase.ACTIVE, first, second, waiting);
        ((Collection<UUID>) get("bracketContestants")).addAll(List.of(first.getUniqueId(), second.getUniqueId()));
        ((Collection<UUID>) get("bracketQueue")).add(waiting.getUniqueId());

        invoke("expireBracketMatch");

        assertEquals(EventPhase.ACTIVE, session.phase());
        assertEquals(Set.of(waiting.getUniqueId()), Set.copyOf(session.participants()));
        assertEquals(Set.of(first.getUniqueId(), second.getUniqueId()), Set.copyOf(session.spectators()));
        assertNotNull(get("bracketTask"));
    }

    @Test
    void timedOutFinalEndsTheEvent() throws Exception {
        Player first = player();
        Player second = player();
        EventSession session = session(EventType.SUMO_1V1, EventPhase.ACTIVE, first, second);
        ((Collection<UUID>) get("bracketContestants")).addAll(List.of(first.getUniqueId(), second.getUniqueId()));

        invoke("expireBracketMatch");

        assertEquals(EventPhase.TROPHY, session.phase());
        assertTrue(session.finalRankings().isEmpty());
    }

    @Test
    void knockedOutTeammateAdvancesWhenTheOtherTeamQuits() throws Exception {
        Player fallen = player();
        Player teammate = player();
        Player quitter = player();
        EventSession session = session(EventType.SUMO_2V2, EventPhase.ACTIVE, teammate, quitter);
        session.spectators().add(fallen.getUniqueId());
        List<UUID> winners = List.of(fallen.getUniqueId(), teammate.getUniqueId());
        var register = EventManager.class.getDeclaredMethod("registerBracketTeam", List.class);
        register.setAccessible(true);
        register.invoke(manager, winners);
        register.invoke(manager, List.of(quitter.getUniqueId()));
        ((Collection<UUID>) get("bracketContestants")).addAll(winners);
        ((Collection<UUID>) get("bracketContestants")).add(quitter.getUniqueId());

        manager.handleQuit(quitter);

        assertEquals(Set.copyOf(winners), Set.copyOf(session.participants()));
        assertEquals(List.of(winners), List.copyOf((Collection<List<UUID>>) get("bracketTeamQueue")));
    }

    @Test
    void everyMemberOfAWinningTeamIsPaidOnce() throws Exception {
        for (EventType type : List.of(EventType.BEDWARS, EventType.FIGHT_2V2, EventType.SUMO_2V2)) {
            Player first = player();
            Player second = player();
            EventSession session = session(type, EventPhase.TROPHY);
            session.finalRankings().addAll(List.of(first.getUniqueId(), second.getUniqueId()));

            var pay = EventManager.class.getDeclaredMethod("payWinner", EventSession.class);
            pay.setAccessible(true);
            pay.invoke(manager, session);

            verify(economy).depositPlayer((OfflinePlayer) first, REWARD);
            verify(economy).depositPlayer((OfflinePlayer) second, REWARD);
        }
    }

    private EventDefinition definition(EventType type) {
        return new EventDefinition(type, "Test", Material.STICK, "", false, false, false);
    }

    private EventSession session(EventType type, EventPhase phase, Player... players) throws Exception {
        EventSession session = new EventSession(definition(type), phase);
        for (Player player : players) {
            session.participants().add(player.getUniqueId());
        }
        var field = EventManager.class.getDeclaredField("session");
        field.setAccessible(true);
        field.set(manager, session);
        return session;
    }

    private void invoke(String name) throws Exception {
        var method = EventManager.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(manager);
    }

    private Object get(String name) throws Exception {
        var field = EventManager.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(manager);
    }

    private Player player() {
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("player");
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getPlayer()).thenReturn(player);
        bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
        bukkit.when(() -> Bukkit.getOfflinePlayer(id)).thenReturn(player);
        return player;
    }
}

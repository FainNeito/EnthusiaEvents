package org.enthusia.events.event;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.config.EventConfigService;
import org.enthusia.events.config.Messages;
import org.enthusia.events.kit.EventKitService;
import org.enthusia.events.util.TeleportService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Players who leave a bracket must stay out of it, and must never stall it. */
// Test-only inspection of legacy private state; do not widen the production API for fixtures.
@SuppressWarnings({"PMD.AvoidAccessibilityAlteration", "unchecked"})
class BracketWithdrawalTest {

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<TeleportService> teleports;
    private BukkitScheduler scheduler;
    private EventManager manager;

    @BeforeEach
    void setUp() {
        EnthusiaEventsPlugin plugin = mock(EnthusiaEventsPlugin.class);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        Messages messages = mock(Messages.class);
        when(messages.format(anyString(), any())).thenReturn("text");
        when(messages.get(anyString())).thenReturn("text");
        when(messages.prefix()).thenReturn("");
        when(plugin.messages()).thenReturn(messages);
        manager = spy(new EventManager(plugin, null, mock(PlayerSnapshotService.class), null, null, null,
                mock(EventConfigService.class), mock(EventKitService.class), null));
        doNothing().when(manager).emergencyCleanupPlayer(any(), anyBoolean());
        scheduler = mock(BukkitScheduler.class);
        when(scheduler.runTaskLater(any(), any(Runnable.class), anyLong())).thenReturn(mock(BukkitTask.class));
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        teleports = mockStatic(TeleportService.class);
    }

    @AfterEach
    void tearDown() {
        teleports.close();
        bukkit.close();
    }

    @Test
    void duoPlayerWhoLeavesMidMatchStaysOutWhenTheirTeammateWins() throws Exception {
        Player leaver = player();
        Player teammate = player();
        Player firstLoser = player();
        Player secondLoser = player();
        EventSession session = duoMatch(leaver, teammate, firstLoser, secondLoser);

        assertTrue(manager.leave(leaver));
        manager.eliminateParticipant(firstLoser, "test");
        manager.eliminateParticipant(secondLoser, "test");

        assertOnlyTeammateAdvances(session, leaver, teammate);
    }

    @Test
    void knockedOutDuoPlayerWhoLeavesStaysOutWhenTheirTeammateWins() throws Exception {
        Player leaver = player();
        Player teammate = player();
        Player firstLoser = player();
        Player secondLoser = player();
        EventSession session = duoMatch(leaver, teammate, firstLoser, secondLoser);

        manager.eliminateParticipant(leaver, "test");
        assertTrue(manager.leave(leaver));
        manager.eliminateParticipant(firstLoser, "test");
        manager.eliminateParticipant(secondLoser, "test");

        assertOnlyTeammateAdvances(session, leaver, teammate);
    }

    @Test
    void knockedOutDuoPlayerWhoStaysStillAdvancesWithTheirTeam() throws Exception {
        Player fallen = player();
        Player teammate = player();
        Player firstLoser = player();
        Player secondLoser = player();
        EventSession session = duoMatch(fallen, teammate, firstLoser, secondLoser);

        manager.eliminateParticipant(fallen, "test");
        manager.eliminateParticipant(firstLoser, "test");
        manager.eliminateParticipant(secondLoser, "test");

        assertTrue(session.participants().contains(fallen.getUniqueId()));
        assertEquals(List.of(List.of(fallen.getUniqueId(), teammate.getUniqueId())),
                List.copyOf((Collection<List<UUID>>) get("bracketTeamQueue")));
    }

    @Test
    void soloContestantLeavingDuringCountdownLetsTheNextMatchStart() throws Exception {
        Player leaver = player();
        soloCountdownDeparture(leaver, () -> manager.leave(leaver));
    }

    @Test
    void soloContestantDisconnectingDuringCountdownLetsTheNextMatchStart() throws Exception {
        Player leaver = player();
        soloCountdownDeparture(leaver, () -> manager.handleQuit(leaver));
    }

    private void soloCountdownDeparture(Player leaver, Runnable departure) throws Exception {
        Player opponent = player();
        Player waiting = player();
        EventSession session = session(EventType.FIGHT_1V1, EventPhase.PRESTART, leaver, opponent, waiting);
        Collection<UUID> contestants = (Collection<UUID>) get("bracketContestants");
        contestants.addAll(List.of(leaver.getUniqueId(), opponent.getUniqueId()));
        ((Collection<UUID>) get("bracketQueue")).add(waiting.getUniqueId());

        departure.run();

        assertTrue(contestants.isEmpty());
        assertNotNull(get("bracketTask"));
        // Fires while the countdown still runs: it must wait, not give up.
        lastScheduledTask().run();
        assertNotNull(get("bracketTask"));
        session.phase(EventPhase.ACTIVE);
        lastScheduledTaskIgnoringKitSetup();
        assertEquals(Set.of(waiting.getUniqueId(), opponent.getUniqueId()), Set.copyOf(contestants));
    }

    private void assertOnlyTeammateAdvances(EventSession session, Player leaver, Player teammate) throws Exception {
        assertFalse(session.participants().contains(leaver.getUniqueId()));
        assertFalse(session.spectators().contains(leaver.getUniqueId()));
        assertEquals(List.of(List.of(teammate.getUniqueId())),
                List.copyOf((Collection<List<UUID>>) get("bracketTeamQueue")));
    }

    private Runnable lastScheduledTask() {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, atLeastOnce()).runTaskLater(any(), task.capture(), anyLong());
        return task.getValue();
    }

    /** The match draw happens before player setup, which needs a real server registry. */
    private void lastScheduledTaskIgnoringKitSetup() {
        Runnable task = lastScheduledTask();
        try {
            task.run();
        } catch (LinkageError | RuntimeException registryUnavailable) {
            assertNotNull(registryUnavailable);
        }
    }

    private EventSession duoMatch(Player first, Player second, Player third, Player fourth) throws Exception {
        EventSession session = session(EventType.FIGHT_2V2, EventPhase.ACTIVE, first, second, third, fourth);
        var register = EventManager.class.getDeclaredMethod("registerBracketTeam", List.class);
        register.setAccessible(true);
        for (List<UUID> team : List.of(List.of(first.getUniqueId(), second.getUniqueId()),
                List.of(third.getUniqueId(), fourth.getUniqueId()))) {
            register.invoke(manager, team);
            ((Collection<UUID>) get("bracketContestants")).addAll(team);
        }
        return session;
    }

    private EventSession session(EventType type, EventPhase phase, Player... players) throws Exception {
        EventSession session = new EventSession(
                new EventDefinition(type, "Test", Material.STICK, "", false, false, false), phase);
        for (Player player : players) {
            session.participants().add(player.getUniqueId());
        }
        var field = EventManager.class.getDeclaredField("session");
        field.setAccessible(true);
        field.set(manager, session);
        return session;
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
        when(player.isOnline()).thenReturn(true);
        bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
        bukkit.when(() -> Bukkit.getOfflinePlayer(id)).thenReturn(player);
        return player;
    }
}

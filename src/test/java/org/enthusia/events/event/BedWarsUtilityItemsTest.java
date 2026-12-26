package org.enthusia.events.event;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitScheduler;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.config.Messages;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Shop items that build or explode must respect the arena and its reset. */
// Test-only inspection of legacy private state; do not widen the production API for fixtures.
@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
class BedWarsUtilityItemsTest {

    private static final String EXPLOSIVE_TAG = "enthusia_bedwars_explosive";

    @TempDir
    private File dataFolder;
    private EventManager manager;
    private EventGameplayListener listener;
    private EventSession session;
    private World world;

    @BeforeEach
    void setUp() {
        manager = mock(EventManager.class);
        EnthusiaEventsPlugin plugin = mock(EnthusiaEventsPlugin.class);
        when(plugin.getName()).thenReturn("EnthusiaEvents");
        when(plugin.namespace()).thenReturn("enthusiaevents");
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        Messages messages = mock(Messages.class);
        when(messages.prefix()).thenReturn("");
        when(plugin.messages()).thenReturn(messages);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            listener = new EventGameplayListener(plugin, manager);
        }
        EventMap map = mock(EventMap.class);
        when(map.region()).thenReturn(new CuboidRegion("world", 0, 50, 0, 100, 100, 100));
        when(map.spawns()).thenReturn(Map.of());
        session = new EventSession(new EventDefinition(
                EventType.BEDWARS, "Test", Material.STICK, "", false, false, false), EventPhase.ACTIVE);
        session.selectedMap(map);
        when(manager.session()).thenReturn(session);
        when(manager.activeMap()).thenReturn(map);
        world = mock(World.class);
        when(world.getName()).thenReturn("world");
    }

    @Test
    void utilityBlocksAreRecordedForTheResetBeforeTheyChangeTheArena() throws Exception {
        Block block = airBlock(10);

        place(block);

        var order = inOrder(manager, block);
        order.verify(manager).recordArenaResetBlock(block);
        order.verify(block).setBlockData(any(), anyBoolean());
    }

    @Test
    void utilityBlocksOutsideTheArenaAreNotPlaced() throws Exception {
        Block block = airBlock(500);

        place(block);

        verify(block, never()).setBlockData(any(), anyBoolean());
    }

    @Test
    void explosivesStillInFlightAfterTheMatchDoNoDamage() {
        session.phase(EventPhase.TROPHY);

        verify(explode(Set.of(EXPLOSIVE_TAG))).setCancelled(true);
        verify(explode(Set.of()), never()).setCancelled(true);
    }

    @Test
    void magicMilkProtectsOnlyTheParticipantWhoDrankIt() throws Exception {
        Player drinker = mock(Player.class);
        UUID drinkerId = UUID.randomUUID();
        when(drinker.getUniqueId()).thenReturn(drinkerId);
        session.participants().add(drinkerId);
        ItemStack milk = mock(ItemStack.class);
        when(milk.getType()).thenReturn(Material.MILK_BUCKET);
        PlayerItemConsumeEvent event = mock(PlayerItemConsumeEvent.class);
        when(event.getPlayer()).thenReturn(drinker);
        when(event.getItem()).thenReturn(milk);

        listener.onDrinkMagicMilk(event);

        assertTrue(isTrapImmune(drinkerId));
        assertFalse(isTrapImmune(UUID.randomUUID()));
    }

    private EntityExplodeEvent explode(Set<String> tags) {
        TNTPrimed tnt = mock(TNTPrimed.class);
        when(tnt.getScoreboardTags()).thenReturn(tags);
        EntityExplodeEvent event = mock(EntityExplodeEvent.class);
        when(event.getEntity()).thenReturn(tnt);
        listener.onExplode(event);
        return event;
    }

    private void place(Block block) throws Exception {
        var method = EventGameplayListener.class.getDeclaredMethod("placeBedWarsUtilityBlock", Block.class, BlockData.class);
        method.setAccessible(true);
        method.invoke(listener, block, mock(BlockData.class));
    }

    private boolean isTrapImmune(UUID uuid) throws Exception {
        var method = EventGameplayListener.class.getDeclaredMethod("isTrapImmune", UUID.class);
        method.setAccessible(true);
        return (boolean) method.invoke(listener, uuid);
    }

    private Block airBlock(int x) {
        Material air = mock(Material.class);
        when(air.isAir()).thenReturn(true);
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(air);
        when(block.getLocation()).thenReturn(new Location(world, x, 60, 10));
        when(block.getWorld()).thenReturn(world);
        return block;
    }
}

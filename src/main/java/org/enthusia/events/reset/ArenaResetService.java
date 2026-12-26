package org.enthusia.events.reset;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.event.CuboidRegion;
import org.enthusia.events.event.EventManager;
import org.enthusia.events.event.EventMap;
import org.enthusia.events.event.EventPhase;
import org.enthusia.events.event.EventSession;
import org.enthusia.events.event.EventType;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@SuppressWarnings("PMD.UseConcurrentHashMap")
public final class ArenaResetService implements Listener {

    private final EnthusiaEventsPlugin plugin;
    private final EventManager eventManager;
    private final SessionBlockTracker sessionBlocks = new SessionBlockTracker();
    private final Map<String, BlockState> originalStates = new LinkedHashMap<>();
    private final Deque<BlockState> pendingRestore = new ArrayDeque<>();
    private BukkitTask resetTask;

    public ArenaResetService(EnthusiaEventsPlugin plugin, EventManager eventManager) {
        this.plugin = plugin;
        this.eventManager = eventManager;
    }

    private String lastFailure = "";

    public boolean isResetting() { return resetTask != null || !pendingRestore.isEmpty()
            || (plugin.arenaRecovery() != null && plugin.arenaRecovery().blocked()); }
    public int pendingBlocks() { return pendingRestore.size(); }
    public String failure() { return lastFailure.isEmpty() ? null : lastFailure; }

    public void reset() {
        if (resetTask != null) return;
        // A retry retains the failed head and every unattempted state.
        if (!originalStates.isEmpty()) {
            pendingRestore.addAll(originalStates.values().stream().toList().reversed());
            originalStates.clear();
        }
        if (pendingRestore.isEmpty()) {
            sessionBlocks.clear();
            pendingPours.clear();
            if (plugin.arenaRecovery() != null) plugin.arenaRecovery().reset();
            return;
        }
        lastFailure = "";
        int perTick = Math.max(100, plugin.getConfig().getInt("reset.max-blocks-per-tick", 2_000));
        if (pendingRestore.size() <= perTick) {
            restoreBatch(pendingRestore.size());
        } else {
            resetTask = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> restoreBatch(perTick), 1L, 1L);
        }
    }

    private void restoreBatch(int perTick) {
        for (int i = 0; i < perTick && !pendingRestore.isEmpty(); i++) {
            BlockState state = pendingRestore.peekFirst();
            try {
                if (!state.update(true, false)) throw new IllegalStateException("BlockState.update returned false");
                pendingRestore.removeFirst();
            } catch (RuntimeException exception) {
                lastFailure = exception.getClass().getSimpleName() + ": " + exception.getMessage();
                cancelResetTask();
                plugin.getLogger().severe("Arena reset paused with " + pendingRestore.size()
                        + " blocks retained. New events are blocked. Retry with /ee resetarena. " + lastFailure);
                return;
            }
        }
        if (pendingRestore.isEmpty()) {
            cancelResetTask();
            sessionBlocks.clear();
            pendingPours.clear();
            if (plugin.arenaRecovery() != null && plugin.isEnabled()) plugin.arenaRecovery().reset();
            plugin.recordSessionEvidence(eventManager.session(), "arena-reset-complete", null);
        }
    }

    @SuppressWarnings("PMD.NullAssignment") // Retire the cancelled Bukkit task reference.
    private void cancelResetTask() {
        if (resetTask != null) { resetTask.cancel(); resetTask = null; }
    }

    /** Finish before Bukkit cancels tasks. Failed states remain retained in memory;
     * this is not a crash-recovery journal. */
    public void finishPendingSynchronously() {
        // Durable work remains on disk for explicit restart reconciliation; never discard it on shutdown.
        if (plugin.arenaRecovery() != null) plugin.arenaRecovery().shutdown();
        cancelResetTask();
        pendingRestore.addAll(originalStates.values().stream().toList().reversed());
        originalStates.clear();
        lastFailure = "";
        restoreBatch(pendingRestore.size());
    }

    public void clear() {
        if (isResetting() || !originalStates.isEmpty())
            throw new IllegalStateException("Cannot discard unrestored arena states");
        sessionBlocks.clear();
        pendingPours.clear();
        lastFailure = "";
    }

    /** True when the block at the location is a cobweb placed during the live session. */
    public boolean isSessionCobweb(Location location) {
        return sessionBlocks.isPlacedCobweb(location);
    }

    /** True when the block at the location is water poured (or flowed from water
     * poured) during the live session. */
    public boolean isSessionWater(Location location) {
        return sessionBlocks.isPlacedWater(location);
    }

    public void recordBlock(Block block) {
        record(block);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        record(event.getBlock());
        if (sessionBlocks.isPlacedCobweb(event.getBlock().getLocation())) {
            // The cobweb is gone; its remembered pre-placement state stays
            // recorded, so the end-of-session restore is a harmless no-op.
            sessionBlocks.untrackCobweb(event.getBlock().getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (trackCurrentSession(event.getBlockPlaced().getLocation())) {
            remember(event.getBlockReplacedState());
        }
        EventSession session = eventManager.session();
        if (session != null && session.phase() == EventPhase.ACTIVE
                && event.getBlockPlaced().getType() == Material.COBWEB) {
            // Cobwebs are the one block the placement allowlist opens up in
            // every event type, so their original state is remembered even
            // in event types the reset tracker otherwise ignores.
            remember(event.getBlockReplacedState());
            sessionBlocks.trackCobweb(event.getBlockPlaced().getLocation());
        }
    }

    /** A pour target's pre-pour state, captured at interact time (see below). */
    private record PendingPour(BlockState state, long capturedAtMillis) {
    }

    private static final long PENDING_POUR_TTL_MILLIS = 2000L;

    private final Map<String, PendingPour> pendingPours = new LinkedHashMap<>();

    /**
     * Phase one of recording a water pour: capture the target block's state
     * while the player is still holding the full bucket. This has to happen
     * at PlayerInteractEvent time. PlayerBucketEmptyEvent is a cancellable
     * intention event: it fires BEFORE the server applies the liquid, so
     * while its handlers run the target cell does not hold the water yet
     * and the event's own item signals do not describe the pour reliably
     * either. Three earlier versions of this recording keyed off signals
     * inside the bucket event (its bucket material, the held item, the
     * target cell's live type) and recorded nothing at all — proven live
     * by three independent checks, 2026-12-07. So the pre-pour state is
     * captured here, and the bucket event only triggers a confirmation one
     * tick later, when the placed water is actually in the world.
     * PRESTART is covered as well as ACTIVE: kits are already in hand by
     * then, and recording early is what guarantees the cleanup.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractCapturePour(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK
                || event.getClickedBlock() == null || event.getBlockFace() == null) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.WATER_BUCKET) {
            return;
        }
        if (!isSessionParticipant(event.getPlayer().getUniqueId())) {
            return;
        }
        Block target = event.getClickedBlock().getRelative(event.getBlockFace());
        long now = System.currentTimeMillis();
        pendingPours.values().removeIf(pending -> now - pending.capturedAtMillis() > PENDING_POUR_TTL_MILLIS);
        pendingPours.put(SessionBlockTracker.key(target.getLocation()),
                new PendingPour(target.getState(), now));
    }

    /**
     * Phase two: a participant's pour was approved (MONITOR with
     * ignoreCancelled, so refused pours — for example BedWars spawn
     * protection — never reach this). Paper's getBlock() here is already
     * the cell the liquid lands in, not the clicked block (a diagnostic
     * pour logged clicked=(5,130,4) but bucket block=(5,131,4); applying
     * getRelative(face) overshoots one cell past the water). The liquid is
     * not in the world yet while this handler runs, so the recording is
     * deferred one tick: consume this click's interact capture now, then
     * confirm against the live cell next tick.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!isSessionParticipant(event.getPlayer().getUniqueId())) {
            return;
        }
        Block target = event.getBlock();
        Location targetLocation = target.getLocation().clone();
        PendingPour pending = pendingPours.remove(SessionBlockTracker.key(targetLocation));
        BlockState captured = pending != null
                && System.currentTimeMillis() - pending.capturedAtMillis() <= PENDING_POUR_TTL_MILLIS
                ? pending.state() : null;
        plugin.getServer().getScheduler().runTask(plugin, () -> confirmPouredWater(targetLocation, captured));
    }

    /**
     * One tick after an approved pour: if the target cell holds water now,
     * a water pour is what happened — remember its pre-pour state (the
     * interact capture, or air when the capture is missing: a pour target
     * is air or a replaceable block in practice, and tracking the water
     * with an air restore still beats leaving it behind) and mark the cell
     * as session water so the fill gate and the flow tracker treat it as
     * the session's own.
     */
    private void confirmPouredWater(Location location, BlockState capturedState) {
        Block block = location.getBlock();
        if (block.getType() != Material.WATER) {
            return;
        }
        if (capturedState != null) {
            remember(capturedState);
        } else {
            BlockState fallback = block.getState();
            fallback.setBlockData(Material.AIR.createBlockData());
            remember(fallback);
        }
        sessionBlocks.trackWater(location);
    }

    private boolean isSessionParticipant(UUID uuid) {
        EventSession session = eventManager.session();
        return session != null
                && (session.phase() == EventPhase.ACTIVE || session.phase() == EventPhase.PRESTART)
                && session.participants().contains(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        for (Block block : event.blockList()) {
            record(block);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFade(BlockFadeEvent event) {
        record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFromTo(BlockFromToEvent event) {
        record(event.getToBlock());
        if (sessionBlocks.isPlacedWater(event.getBlock().getLocation())) {
            // Session water running downhill or spreading: every block it
            // reaches becomes session water too, with its own pre-flow
            // state remembered, so cleanup restores the whole pool.
            remember(event.getToBlock().getState());
            sessionBlocks.trackWater(event.getToBlock().getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent event) {
        if (!plugin.getConfig().getBoolean("reset.track-physics", false)) {
            return;
        }
        record(event.getBlock());
    }

    private void record(Block block) {
        if (trackCurrentSession(block.getLocation())) {
            remember(block.getState());
        }
    }

    private void remember(BlockState state) {
        originalStates.putIfAbsent(key(state.getLocation()), state);
    }

    private boolean trackCurrentSession(Location location) {
        EventSession session = eventManager.session();
        if (session == null || session.phase() != EventPhase.ACTIVE || !isResetTracked(session.definition().type())) {
            return false;
        }
        EventMap map = session.selectedMap();
        CuboidRegion region = map == null ? null : map.region();
        return region != null && region.contains(location);
    }

    private boolean isResetTracked(EventType type) {
        return type == EventType.RUNNER
                || type == EventType.SPLEEF
                || type == EventType.SPLEGG
                || type == EventType.BEDWARS
                || type == EventType.SKYWARS
                || type == EventType.BLOCK_PARTY;
    }

    private String key(Location location) {
        return location.getWorld().getName().toLowerCase(Locale.ROOT) + ":"
                + location.getBlockX() + ":" + location.getBlockY() + ":" + location.getBlockZ();
    }
}

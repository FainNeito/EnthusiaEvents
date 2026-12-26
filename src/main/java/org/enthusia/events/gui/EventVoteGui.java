package org.enthusia.events.gui;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.command.PendingStartConfirmations;
import org.enthusia.events.event.EventDefinition;
import org.enthusia.events.event.EventManager;
import org.enthusia.events.event.EventPhase;
import org.enthusia.events.event.EventSession;
import org.enthusia.events.event.EventType;
import org.enthusia.events.util.MoneyFormat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@SuppressWarnings("PMD.NPathComplexity")
public final class EventVoteGui {

    /** Same window the command path gives a player to confirm a paid start. */
    private static final long START_CONFIRM_WINDOW_MILLIS = 10_000L;

    private final EnthusiaEventsPlugin plugin;
    private final EventManager eventManager;
    private final NamespacedKey eventTypeKey;
    /** Paid starts from the GUI need the same informed confirm as /event start (FIX-1). */
    private final PendingStartConfirmations startConfirmations =
            new PendingStartConfirmations(START_CONFIRM_WINDOW_MILLIS);

    public EventVoteGui(EnthusiaEventsPlugin plugin, EventManager eventManager) {
        this.plugin = plugin;
        this.eventManager = eventManager;
        this.eventTypeKey = new NamespacedKey(plugin, "event-type");
    }

    public void openStart(Player player) {
        if (eventManager.hasSession()) {
            plugin.messages().send(player, "event-start-failed", Map.of(
                    "reason", eventManager.manualStartFailureReason(player, null, false)
            ));
            return;
        }
        // Build from the full registry so unavailable events stay visible, greyed (E3).
        List<EventDefinition> choices = plugin.eventRegistry().all();
        if (choices.isEmpty()) {
            plugin.messages().send(player, "vote-empty");
            return;
        }
        int size = choices.size() <= 18 ? 27 : 54;
        Inventory inventory = Bukkit.createInventory(new StartHolder(), size, GuiStyle.title("Start Event"));
        populateStart(inventory, player, null);
        player.openInventory(inventory);
    }

    /** (Re)build the start items; the armed event (if any) renders in its confirm state. */
    private void populateStart(Inventory inventory, Player player, EventType armed) {
        GuiStyle.fill(inventory);
        List<EventDefinition> choices = plugin.eventRegistry().all();
        double cost = eventManager.manualStartCost(player, false);
        int size = inventory.getSize();
        int slot = 0;
        for (EventDefinition definition : choices) {
            if (slot >= size - 9) {
                break;
            }
            String unavailable = unavailableReason(definition.type());
            boolean isArmed = definition.type() == armed;
            inventory.setItem(slot++, unavailable == null
                    ? eventItem(definition, isArmed
                            ? plugin.messages().get("start-gui-confirm-click")
                            : "Click to start this event.", cost, isArmed)
                    : unavailableItem(definition, unavailable));
        }
        inventory.setItem(size - 5, GuiStyle.closeButton(plugin));
    }

    /** Null when the event can be started; otherwise the messages.yml key explaining why not. */
    private String unavailableReason(EventType type) {
        if (eventManager.isEventDisabled(type)) {
            return "start-gui-unavailable-disabled";
        }
        if (plugin.maps().usableMapsFor(type).isEmpty()) {
            return "start-gui-unavailable-setup";
        }
        return null;
    }

    public void open(Player player) {
        EventSession session = eventManager.session();
        if (session == null || session.phase() != EventPhase.VOTE) {
            plugin.messages().send(player, "vote-not-active");
            return;
        }
        Inventory inventory = Bukkit.createInventory(new VoteHolder(), 27, GuiStyle.title("Event Vote"));
        populateVote(inventory, player, session);
        player.openInventory(inventory);
    }

    /** (Re)build the vote items inside an existing inventory so clicks refresh in place (E2). */
    private void populateVote(Inventory inventory, Player player, EventSession session) {
        GuiStyle.fill(inventory);
        List<Map.Entry<EventType, Integer>> entries = new ArrayList<>(session.votes().entrySet());
        int slot = GuiStyle.centeredStart(9, entries.size());
        EventType mine = eventManager.playerVote(player.getUniqueId());
        for (Map.Entry<EventType, Integer> entry : entries) {
            if (slot >= 18) {
                break;
            }
            EventDefinition definition = plugin.eventRegistry().definition(entry.getKey());
            if (definition != null) {
                inventory.setItem(slot++, voteItem(definition, entry.getValue(), entry.getKey() == mine));
            }
        }
        // Live countdown from EventManager (batch-2 integration accessor).
        long voteSeconds = eventManager.voteSecondsRemaining();
        inventory.setItem(22, GuiStyle.button(Material.CLOCK,
                plugin.messages().format("vote-gui-time-left", Map.of("time", GuiStyle.formatDuration(voteSeconds))),
                List.of()));
        inventory.setItem(26, GuiStyle.closeButton(plugin));
    }

    public void handleClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof VoteHolder) && !(holder instanceof StartHolder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ItemStack current = event.getCurrentItem();
        if (current == null || current.getType() == Material.AIR || !current.hasItemMeta()) {
            return;
        }
        if (current.getType() == Material.BARRIER) {
            player.closeInventory();
            return;
        }
        PersistentDataContainer pdc = current.getItemMeta().getPersistentDataContainer();
        String typeName = pdc.get(eventTypeKey, PersistentDataType.STRING);
        if (typeName == null || typeName.isBlank()) {
            // Filler, clock and greyed-out (unavailable) start items land here: click does nothing.
            return;
        }
        EventType eventType = EventType.valueOf(typeName);
        if (holder instanceof StartHolder) {
            EventDefinition definition = plugin.eventRegistry().definition(eventType);
            if (definition == null || unavailableReason(eventType) != null) {
                return;
            }
            // Match the command path's informed confirm (FIX-1): the first
            // click on a paid start only shows the price and arms the item;
            // a second click on the same event inside the window charges.
            double cost = eventManager.manualStartCost(player, false);
            if (cost > 0.0D && !startConfirmations.tryConfirm(
                    player.getUniqueId(), eventType, System.currentTimeMillis())) {
                plugin.messages().send(player, "event-start-confirm-gui", Map.of(
                        "event", definition.displayName(),
                        "amount", MoneyFormat.format(cost),
                        "seconds", String.valueOf(START_CONFIRM_WINDOW_MILLIS / 1000L)
                ));
                populateStart(event.getInventory(), player, eventType);
                return;
            }
            player.closeInventory();
            if (!eventManager.startManualVote(player, definition, false)) {
                plugin.messages().send(player, "event-start-failed", Map.of(
                        "reason", eventManager.manualStartFailureReason(player, definition, false)
                ));
            }
            return;
        }
        eventManager.castVote(player, eventType);
        EventSession session = eventManager.session();
        if (session != null && session.phase() == EventPhase.VOTE) {
            populateVote(event.getInventory(), player, session);
        }
    }

    public void closeVoteViews() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof VoteHolder) {
                player.closeInventory();
            }
        }
    }

    private ItemStack voteItem(EventDefinition definition, int votes, boolean mine) {
        ItemStack item = new ItemStack(definition.icon());
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.YELLOW + definition.displayName());
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + definition.description());
        lore.add(plugin.messages().format("vote-gui-vote-count", Map.of("votes", String.valueOf(votes))));
        if (mine) {
            lore.add(plugin.messages().get("vote-gui-your-vote"));
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        lore.add(plugin.messages().get("vote-gui-click"));
        meta.setLore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        meta.getPersistentDataContainer().set(eventTypeKey, PersistentDataType.STRING, definition.type().name());
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack unavailableItem(EventDefinition definition, String reasonKey) {
        ItemStack item = new ItemStack(definition.icon());
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.DARK_GRAY + definition.displayName());
        // No event-type PDC tag: handleClick treats the item as inert.
        meta.setLore(List.of(
                ChatColor.GRAY + definition.description(),
                plugin.messages().get(reasonKey)
        ));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack eventItem(EventDefinition definition, String action, double cost, boolean armed) {
        ItemStack item = new ItemStack(definition.icon());
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.YELLOW + definition.displayName());
        if (armed) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        String costLine = cost > 0.0D
                ? ChatColor.GOLD + "Cost: " + ChatColor.WHITE + "$"
                        + MoneyFormat.format(cost) + ChatColor.GOLD + " to start"
                : ChatColor.GOLD + "Cost: " + ChatColor.WHITE + "Free" + ChatColor.GOLD + " for you";
        int minPlayers = plugin.getConfig().getInt("events.min-players", 2);
        long duration = plugin.getConfig().getLong("schedule.active-phase-seconds", 600L);
        double reward = plugin.getConfig().getDouble("economy.winner-reward", 100.0D);
        meta.setLore(List.of(
                ChatColor.GRAY + definition.description(),
                costLine,
                plugin.messages().format("start-gui-min-players", Map.of("min", String.valueOf(minPlayers))),
                plugin.messages().format("start-gui-duration", Map.of("duration", GuiStyle.formatDuration(duration))),
                plugin.messages().format("start-gui-reward", Map.of("amount", MoneyFormat.format(reward))),
                ChatColor.GREEN + action
        ));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        meta.getPersistentDataContainer().set(eventTypeKey, PersistentDataType.STRING, definition.type().name());
        item.setItemMeta(meta);
        return item;
    }

    private static final class VoteHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private static final class StartHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }
}

package org.enthusia.events.chat;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.scheduler.BukkitTask;
import org.enthusia.events.EnthusiaEventsPlugin;
import org.enthusia.events.util.MoneyFormat;

import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@SuppressWarnings("PMD.NullAssignment")
public final class ChatEventService implements Listener {

    private final EnthusiaEventsPlugin plugin;
    private volatile Economy economy;

    /** Late binding for a Vault provider that registered after construction. */
    public void bindEconomy(Economy economy) {
        if (economy != null) {
            this.economy = economy;
        }
    }
    private final File file;
    private final List<TriviaQuestion> triviaQuestions = new ArrayList<>();
    private BukkitTask task;
    /** Several checks a minute, so a lagging server cannot step over a configured minute. */
    private static final long CHECK_INTERVAL_SECONDS = 20L;

    private ChatPrompt activePrompt;
    private LocalDateTime lastMinute;

    public ChatEventService(EnthusiaEventsPlugin plugin, Economy economy) {
        this.plugin = plugin;
        this.economy = economy;
        File directory = new File(plugin.getDataFolder(), "chat-events");
        if (!directory.exists() && !directory.mkdirs()) {
            plugin.getLogger().warning("Could not create chat-events folder.");
        }
        this.file = new File(directory, "chat-events.yml");
        reload();
    }

    public void reload() {
        if (!file.exists()) {
            writeDefaults();
        }
        triviaQuestions.clear();
        triviaQuestions.addAll(parseTrivia(YamlConfiguration.loadConfiguration(file)));
    }

    /**
     * Read the trivia pool from chat-events.yml. The current format is a
     * simple list of question/answer pairs; the original indexed-section
     * format (trivia.0.question, trivia.0.answer, ...) still loads so
     * existing files keep working (audit C12).
     */
    static List<TriviaQuestion> parseTrivia(YamlConfiguration yaml) {
        List<TriviaQuestion> questions = new ArrayList<>();
        for (Map<?, ?> entry : yaml.getMapList("trivia")) {
            String question = entry.get("question") == null ? "" : String.valueOf(entry.get("question"));
            String answer = entry.get("answer") == null ? "" : String.valueOf(entry.get("answer")).trim().toLowerCase(Locale.ROOT);
            if (!question.isBlank() && !answer.isBlank()) {
                questions.add(new TriviaQuestion(question, answer));
            }
        }
        if (!questions.isEmpty()) {
            return questions;
        }
        ConfigurationSection trivia = yaml.getConfigurationSection("trivia");
        if (trivia != null) {
            for (String key : trivia.getKeys(false)) {
                ConfigurationSection section = trivia.getConfigurationSection(key);
                if (section != null) {
                    String question = section.getString("question", "");
                    String answer = section.getString("answer", "").trim().toLowerCase(Locale.ROOT);
                    if (!question.isBlank() && !answer.isBlank()) {
                        questions.add(new TriviaQuestion(question, answer));
                    }
                }
            }
        }
        return questions;
    }

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L * CHECK_INTERVAL_SECONDS);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        activePrompt = null;
        lastMinute = null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        ChatPrompt prompt = activePrompt;
        if (prompt == null || !normalize(event.getMessage()).equals(prompt.answer())) {
            return;
        }
        event.setCancelled(true);
        activePrompt = null;
        Bukkit.getScheduler().runTask(plugin, () -> rewardWinner(event.getPlayer(), prompt));
    }

    private void tick() {
        if (!plugin.getConfig().getBoolean("chat-events.enabled", false)) {
            return;
        }
        LocalDateTime minute = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES);
        List<Integer> minutes = plugin.getConfig().getIntegerList("schedule.chat-event-minutes");
        if (minutes.isEmpty()) {
            minutes = List.of(0, 15, 30, 45);
        }
        if (!isDue(minute, lastMinute, minutes)) {
            return;
        }
        lastMinute = minute;
        startPrompt();
    }

    /** Compares the full time, not the minute of the hour, so a single configured minute fires every hour. */
    static boolean isDue(LocalDateTime minute, LocalDateTime lastFired, List<Integer> configuredMinutes) {
        return !minute.equals(lastFired) && configuredMinutes.contains(minute.getMinute());
    }

    private void startPrompt() {
        int choice = ThreadLocalRandom.current().nextInt(3);
        activePrompt = switch (choice) {
            case 0 -> triviaPrompt();
            case 1 -> mathPrompt();
            default -> scramblePrompt();
        };
        if (activePrompt == null) {
            return;
        }
        ChatPrompt prompt = activePrompt;
        double reward = plugin.getConfig().getDouble("chat-events.reward", 50.0D);
        Bukkit.broadcastMessage(plugin.messages().format("chat-event-question", Map.of(
                "question", prompt.question(),
                "reward", MoneyFormat.format(reward))));
        long windowSeconds = Math.max(1L, plugin.getConfig().getLong("chat-events.answer-window-seconds", 45L));
        long halfwaySeconds = halfwayDelaySeconds(windowSeconds);
        if (halfwaySeconds > 0L) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (activePrompt == prompt) {
                    Bukkit.broadcastMessage(plugin.messages().format("chat-event-halfway", Map.of(
                            "seconds", String.valueOf(secondsRemainingAtHalfway(windowSeconds)),
                            "reward", MoneyFormat.format(reward))));
                }
            }, halfwaySeconds * 20L);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (activePrompt == prompt) {
                Bukkit.broadcastMessage(plugin.messages().format("chat-event-expired", Map.of(
                        "answer", prompt.answer())));
                activePrompt = null;
            }
        }, windowSeconds * 20L);
    }

    private ChatPrompt triviaPrompt() {
        if (triviaQuestions.isEmpty()) {
            return mathPrompt();
        }
        TriviaQuestion question = triviaQuestions.get(ThreadLocalRandom.current().nextInt(triviaQuestions.size()));
        return new ChatPrompt("Trivia: " + question.question(), question.answer());
    }

    private ChatPrompt mathPrompt() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int left = random.nextInt(8, 61);
        int right = random.nextInt(3, 31);
        boolean multiply = random.nextBoolean();
        int answer = multiply ? left * right : left + right;
        return new ChatPrompt("Math: first to answer " + left + (multiply ? " x " : " + ") + right + " wins.", String.valueOf(answer));
    }

    private ChatPrompt scramblePrompt() {
        List<String> words = plugin.getConfig().getStringList("chat-events.scramble-words");
        if (words.isEmpty()) {
            words = List.of("enthusia", "events", "minecraft", "challenge", "winner");
        }
        String answer = words.get(ThreadLocalRandom.current().nextInt(words.size())).toLowerCase(Locale.ROOT);
        List<Character> letters = new ArrayList<>();
        for (char character : answer.toCharArray()) {
            letters.add(character);
        }
        java.util.Collections.shuffle(letters);
        StringBuilder scrambled = new StringBuilder();
        letters.forEach(scrambled::append);
        return new ChatPrompt("Unscramble: " + scrambled, answer);
    }

    private void rewardWinner(Player player, ChatPrompt prompt) {
        double reward = plugin.getConfig().getDouble("chat-events.reward", 50.0D);
        if (economy != null && reward > 0.0D
                && !org.enthusia.events.util.EconomyDeposits.deposit(economy, player, reward)) {
            plugin.getLogger().warning("Chat event reward of " + MoneyFormat.format(reward)
                    + " for " + player.getName() + " could not be deposited.");
        }
        Bukkit.broadcastMessage(plugin.messages().format("chat-event-winner", Map.of(
                "player", player.getName(),
                "amount", MoneyFormat.format(reward),
                "answer", prompt.answer())));
    }

    private void writeDefaults() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("config-version", 1);
        List<Map<String, String>> trivia = new ArrayList<>();
        for (String[] pair : DEFAULT_TRIVIA) {
            trivia.add(Map.of("question", pair[0], "answer", pair[1]));
        }
        yaml.set("trivia", trivia);
        yaml.setComments("trivia", List.of(
                "Trivia questions for chat events. Add your own in the same shape:",
                "  - question: \"Your question here?\"",
                "    answer: \"short answer\"",
                "Answers are matched case-insensitively - keep them short and unambiguous."));
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to create chat-events/chat-events.yml: " + e.getMessage());
        }
    }

    /** The shipped trivia pool: short questions with one clear answer each. */
    private static final String[][] DEFAULT_TRIVIA = {
            {"What material is used to craft a bed in Minecraft?", "wool"},
            {"How many obsidian blocks are required for a full Nether portal frame?", "14"},
            {"What boss drops a Nether Star?", "wither"},
            {"What do you get for smelting sand in a furnace?", "glass"},
            {"Which hostile mob explodes when it gets close to a player?", "creeper"},
            {"How many hearts does a player have at full health?", "10"},
            {"How many planks does one log craft into?", "4"},
            {"What do bees produce inside their hives and nests?", "honey"},
            {"How many eyes of ender does a full End Portal frame hold?", "12"},
            {"Which mob trades goods for emeralds?", "villager"},
            {"Which animal can be tamed by feeding it bones?", "wolf"},
            {"What do you feed cows to breed them?", "wheat"},
            {"How many iron ingots does a full set of iron armour cost?", "24"},
            {"What block lets you set your respawn point in the Nether?", "respawn anchor"},
            {"Which dust makes a potion last longer when brewed in?", "redstone"},
            {"What item do you hold to lead animals around?", "lead"},
            {"Which mob drops a totem of undying when killed?", "evoker"},
            {"How many minutes does one full Minecraft day and night cycle last?", "20"},
    };

    /** Seconds after the prompt starts when the halfway warning fires. */
    static long halfwayDelaySeconds(long windowSeconds) {
        return windowSeconds / 2L;
    }

    /** Seconds left in the answer window when the halfway warning fires. */
    static long secondsRemainingAtHalfway(long windowSeconds) {
        return windowSeconds - halfwayDelaySeconds(windowSeconds);
    }

    private String normalize(String value) {
        return ChatColor.stripColor(value == null ? "" : value).trim().toLowerCase(Locale.ROOT);
    }

    private record ChatPrompt(String question, String answer) {
    }

    record TriviaQuestion(String question, String answer) {
    }
}

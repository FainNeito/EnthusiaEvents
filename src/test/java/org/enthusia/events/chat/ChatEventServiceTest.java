package org.enthusia.events.chat;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatEventServiceTest {

    @Test
    void halfwayWarningFiresHalfwayThroughTheWindow() {
        assertEquals(30L, ChatEventService.halfwayDelaySeconds(60L));
        assertEquals(30L, ChatEventService.secondsRemainingAtHalfway(60L));
    }

    @Test
    void oddWindowsRoundTheDelayDownAndReportTheTrueSecondsLeft() {
        // Default 45s window: warn after 22s, when 23s actually remain.
        assertEquals(22L, ChatEventService.halfwayDelaySeconds(45L));
        assertEquals(23L, ChatEventService.secondsRemainingAtHalfway(45L));
    }

    @Test
    void oneSecondWindowHasNoHalfwayWarning() {
        assertEquals(0L, ChatEventService.halfwayDelaySeconds(1L));
        assertEquals(1L, ChatEventService.secondsRemainingAtHalfway(1L));
    }

    @Test
    void triviaListFormatLoadsAndNormalisesAnswers() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                trivia:
                  - question: "What boss drops a Nether Star?"
                    answer: "Wither"
                  - question: "How many hearts at full health?"
                    answer: " 10 "
                """);
        List<ChatEventService.TriviaQuestion> questions = ChatEventService.parseTrivia(yaml);
        assertEquals(2, questions.size());
        assertEquals("wither", questions.get(0).answer());
        assertEquals("10", questions.get(1).answer());
    }

    @Test
    void triviaLegacyIndexedFormatStillLoads() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                trivia:
                  '0':
                    question: "What material is used to craft a bed in Minecraft?"
                    answer: "wool"
                  '1':
                    question: "What boss drops a Nether Star?"
                    answer: "wither"
                """);
        List<ChatEventService.TriviaQuestion> questions = ChatEventService.parseTrivia(yaml);
        assertEquals(2, questions.size());
        assertEquals("wool", questions.get(0).answer());
    }

    @Test
    void triviaSkipsBlankEntries() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                trivia:
                  - question: ""
                    answer: "wool"
                  - question: "A real question?"
                    answer: ""
                  - question: "Another real question?"
                    answer: "glass"
                """);
        List<ChatEventService.TriviaQuestion> questions = ChatEventService.parseTrivia(yaml);
        assertEquals(1, questions.size());
        assertTrue(questions.get(0).question().contains("Another"));
    }

    @Test
    void aSingleConfiguredMinuteFiresEveryHourButOnlyOncePerMinute() {
        LocalDateTime first = LocalDateTime.of(2026, 1, 1, 10, 15);
        assertTrue(ChatEventService.isDue(first, null, List.of(15)));
        assertFalse(ChatEventService.isDue(first, first, List.of(15)));
        assertFalse(ChatEventService.isDue(first.plusMinutes(1), first, List.of(15)));
        assertTrue(ChatEventService.isDue(first.plusHours(1), first, List.of(15)));
    }
}

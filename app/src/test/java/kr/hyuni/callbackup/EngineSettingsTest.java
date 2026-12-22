package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class EngineSettingsTest {
  @Test
  public void defaultPriorityListsAllFourEngines() {
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai"),
        EngineSettings.parsePriority(EngineSettings.DEFAULT_PRIORITY));
    for (String id : EngineSettings.ENGINES) {
      assertFalse(EngineSettings.name(id).isEmpty());
      assertFalse(EngineSettings.badge(id).isEmpty());
      assertFalse(EngineSettings.summary(id).isEmpty());
      assertFalse(EngineSettings.site(id).isEmpty());
      assertTrue(EngineSettings.site(id).startsWith("https://"));
    }
    assertEquals("무료", EngineSettings.badge("gemini"));
    assertEquals("무료", EngineSettings.badge("groq"));
    assertEquals("무료 체험", EngineSettings.badge("deepgram"));
    assertEquals("유료", EngineSettings.badge("openai"));
    assertEquals("ChatGPT", EngineSettings.name("openai"));
  }

  @Test
  public void parsePriorityNormalizesUnknownAndDuplicates() {
    assertEquals(
        Arrays.asList("groq", "gemini", "deepgram", "openai"),
        EngineSettings.parsePriority(" groq, gemini, groq, nope "));
    assertEquals(
        Arrays.asList("openai", "gemini", "groq", "deepgram"),
        EngineSettings.parsePriority("openai"));
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai"),
        EngineSettings.parsePriority(null));
  }

  @Test
  public void moveSwapsNeighboursAndClampsEdges() {
    String order = EngineSettings.DEFAULT_PRIORITY;
    assertEquals("groq,gemini,deepgram,openai", EngineSettings.move(order, "groq", -1));
    assertEquals("gemini,deepgram,groq,openai", EngineSettings.move(order, "groq", 1));
    assertEquals(order, EngineSettings.move(order, "gemini", -1));
    assertEquals(order, EngineSettings.move(order, "openai", 1));
    String moved = EngineSettings.move(order, "openai", -1);
    assertEquals("gemini,groq,openai,deepgram", moved);
    assertEquals("gemini,openai,groq,deepgram", EngineSettings.move(moved, "openai", -1));
    assertEquals(order, EngineSettings.move(moved, "openai", 1));
    assertEquals("gemini,groq,openai,deepgram", EngineSettings.join(EngineSettings.parsePriority(moved)));
  }

  @Test
  public void chooseFollowsPriorityAndSkipsOffOrWithoutKey() {
    List<String> order = EngineSettings.parsePriority("gemini,groq,deepgram,openai");
    Set<String> keys = new HashSet<>(Arrays.asList("gemini", "groq", "openai"));
    Set<String> enabled = new HashSet<>(Arrays.asList("gemini", "groq", "openai"));
    assertEquals("gemini", EngineSettings.choose(order, enabled, keys));
    enabled.remove("gemini");
    assertEquals("groq", EngineSettings.choose(order, enabled, keys));
    enabled.remove("groq");
    assertEquals("openai", EngineSettings.choose(order, enabled, keys));
    keys.remove("openai");
    assertEquals("", EngineSettings.choose(order, enabled, keys));
    // Gemini key present but switched off falls back to the next ready engine.
    enabled.add("gemini");
    enabled.add("groq");
    enabled.remove("gemini");
    keys.add("groq");
    assertEquals("groq", EngineSettings.choose(order, enabled, keys));
  }

  @Test
  public void searchEnginePrefersGeminiThenOpenai() {
    assertEquals("gemini", EngineSettings.searchEngine(new HashSet<>(Arrays.asList("groq", "gemini", "openai"))));
    assertEquals("openai", EngineSettings.searchEngine(new HashSet<>(Arrays.asList("groq", "openai"))));
    assertEquals("", EngineSettings.searchEngine(new HashSet<>(Arrays.asList("groq", "deepgram"))));
    assertEquals("", EngineSettings.searchEngine(null));
  }

  @Test
  public void secretNamesKeepLegacyKeys() {
    assertEquals("gemini", EngineSettings.keyName("gemini"));
    assertEquals("key", EngineSettings.keyName("openai"));
    assertEquals("groq", EngineSettings.keyName("groq"));
    assertEquals("deepgram", EngineSettings.keyName("deepgram"));
    assertEquals("geminiAt", EngineSettings.legacyPref("gemini"));
    assertEquals("enabled", EngineSettings.legacyPref("openai"));
    assertNull(EngineSettings.legacyPref("groq"));
  }
}

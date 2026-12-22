package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class EngineOrderTest {
  @Test
  public void connectedEnginesComeFirstInPriorityOrder() {
    Set<String> connected = new LinkedHashSet<>(Arrays.asList("openai", "gemini"));
    assertEquals(
        Arrays.asList("gemini", "openai", "groq", "deepgram"),
        EngineSettings.ordered(EngineSettings.DEFAULT_PRIORITY, connected));
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai"),
        EngineSettings.ordered(EngineSettings.DEFAULT_PRIORITY, Collections.emptySet()));
    assertEquals(
        Arrays.asList("groq", "deepgram", "gemini", "openai"),
        EngineSettings.ordered(
            "groq,deepgram,gemini,openai", new LinkedHashSet<>(Arrays.asList("groq", "deepgram"))));
  }

  @Test
  public void moveConnectedOnlyReordersWithinConnectedGroup() {
    Set<String> connected = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "openai"));
    String csv = EngineSettings.DEFAULT_PRIORITY; // gemini,groq,deepgram,openai
    assertEquals(
        "groq,gemini,deepgram,openai",
        EngineSettings.moveConnected(csv, "groq", -1, connected));
    // Swapping groq down skips the disconnected deepgram and lands on openai.
    assertEquals(
        "gemini,openai,deepgram,groq",
        EngineSettings.moveConnected(csv, "groq", 1, connected));
    // Disconnected engines cannot move at all.
    assertEquals(csv, EngineSettings.moveConnected(csv, "deepgram", -1, connected));
    // Edge clamps.
    assertEquals(csv, EngineSettings.moveConnected(csv, "gemini", -1, connected));
    assertEquals(csv, EngineSettings.moveConnected(csv, "openai", 1, connected));
  }

  @Test
  public void canMoveConnectedMatchesBounds() {
    Set<String> connected = new LinkedHashSet<>(Arrays.asList("gemini", "openai"));
    String csv = EngineSettings.DEFAULT_PRIORITY;
    assertFalse(EngineSettings.canMoveConnected(csv, "gemini", -1, connected));
    assertTrue(EngineSettings.canMoveConnected(csv, "gemini", 1, connected));
    assertTrue(EngineSettings.canMoveConnected(csv, "openai", -1, connected));
    assertFalse(EngineSettings.canMoveConnected(csv, "openai", 1, connected));
    assertFalse(EngineSettings.canMoveConnected(csv, "groq", -1, connected));
  }

  @Test
  public void deepgramSummaryMentionsCredit() {
    String summary = EngineSettings.summary("deepgram");
    assertTrue(summary.contains("$200"));
    assertTrue(summary.contains("무료 체험"));
    assertTrue(summary.contains("화자 자동 구분"));
    assertFalse(summary.contains("~"));
  }

  @Test
  public void whisperIsIncludedOnlyWhenModelIsReady() {
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai"),
        EngineSettings.parsePriority(EngineSettings.DEFAULT_PRIORITY, false));
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai", "whisper"),
        EngineSettings.parsePriority(EngineSettings.DEFAULT_PRIORITY, true));
    // A saved whisper position survives when the model is ready, and is dropped when it is not.
    assertEquals(
        Arrays.asList("whisper", "gemini", "groq", "deepgram", "openai"),
        EngineSettings.parsePriority("whisper,gemini,groq,deepgram,openai", true));
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai"),
        EngineSettings.parsePriority("whisper,gemini,groq,deepgram,openai", false));
    assertEquals("whisper,gemini,groq,deepgram,openai", EngineSettings.join(Arrays.asList("whisper", "gemini", "groq", "deepgram", "openai"), true));
    assertEquals("gemini,groq,deepgram,openai", EngineSettings.join(Arrays.asList("whisper", "gemini", "groq", "deepgram", "openai"), false));
  }

  @Test
  public void whisperIsDefaultLastFallbackAndCanBeMovedToFirst() {
    Set<String> connected = new LinkedHashSet<>(Arrays.asList("gemini", "whisper"));
    assertEquals(
        Arrays.asList("gemini", "whisper", "groq", "deepgram", "openai"),
        EngineSettings.ordered(EngineSettings.DEFAULT_PRIORITY, connected, true));
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai"),
        EngineSettings.ordered(EngineSettings.DEFAULT_PRIORITY, connected, false));
    Set<String> both = new LinkedHashSet<>(Arrays.asList("openai", "whisper"));
    String csv = EngineSettings.DEFAULT_PRIORITY;
    assertEquals(
        "gemini,groq,deepgram,whisper,openai",
        EngineSettings.moveConnected(csv, "whisper", -1, both, true));
    String moved = "gemini,groq,deepgram,openai,whisper";
    Set<String> all =
        new LinkedHashSet<>(Arrays.asList("gemini", "groq", "deepgram", "openai", "whisper"));
    for (int k = 0; k < 4; k++) moved = EngineSettings.moveConnected(moved, "whisper", -1, all, true);
    assertEquals("whisper,gemini,groq,deepgram,openai", moved);
    assertTrue(EngineSettings.canMoveConnected(csv, "whisper", -1, both, true));
    assertFalse(EngineSettings.canMoveConnected(csv, "whisper", -1, both, false));
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "whisper", "openai"),
        EngineSettings.parsePriority(
            EngineSettings.moveConnected(csv, "openai", 1, both, true), true));
  }

  @Test
  public void whisperCopyAndBadgeAreReady() {
    assertFalse(EngineSettings.name("whisper").isEmpty());
    assertFalse(EngineSettings.badge("whisper").isEmpty());
    assertFalse(EngineSettings.summary("whisper").isEmpty());
    assertFalse(EngineSettings.summary("whisper").contains("~"));
    assertEquals("무료", EngineSettings.badge("whisper"));
    assertTrue(EngineSettings.isWhisper("whisper"));
    assertFalse(EngineSettings.isEngine("whisper"));
  }

  @Test
  public void reorderingPreservesSavedWhisperPositionWhileModelIsNotReady() {
    Set<String> connected =
        new LinkedHashSet<>(Arrays.asList("gemini", "groq", "deepgram", "openai"));
    String saved = "gemini,groq,whisper,deepgram,openai";
    // whisperReady=false 여도 저장된 whisper 토큰이 사라지지 않고 상대 순서를 지킨다.
    assertEquals(
        "gemini,deepgram,whisper,groq,openai",
        EngineSettings.moveConnected(saved, "groq", 1, connected, false));
    assertEquals(
        "groq,gemini,whisper,deepgram,openai",
        EngineSettings.moveConnected(saved, "groq", -1, connected, false));
    // 순위 변경이 없거나 불가능한 이동에서도 whisper 가 보존된다.
    assertEquals(saved, EngineSettings.moveConnected(saved, "gemini", -1, connected, false));
    Set<String> without = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "openai"));
    assertEquals(saved, EngineSettings.moveConnected(saved, "deepgram", -1, without, false));
    // whisper 가 맨 끝에 저장돼 있으면 그 자리 그대로.
    assertEquals(
        "groq,gemini,deepgram,openai,whisper",
        EngineSettings.moveConnected(
            "gemini,groq,deepgram,openai,whisper", "groq", -1, connected, false));
    assertEquals(
        "gemini,groq,whisper,deepgram,openai",
        EngineSettings.normalizeSavedCsv(saved));
  }
}

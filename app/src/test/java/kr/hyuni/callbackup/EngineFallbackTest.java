package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class EngineFallbackTest {
  static final Set<String> ALL = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "deepgram", "openai"));

  @Test
  public void readyListReturnsEverySwitchedOnEngineWithKeyInPriorityOrder() {
    Set<String> enabled = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "openai"));
    Set<String> keys = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "deepgram"));
    assertEquals(
        Arrays.asList("gemini", "groq"),
        EngineSettings.readyList(EngineSettings.DEFAULT_PRIORITY, enabled, keys));
    // 순위를 바꾸면 그 순서대로.
    assertEquals(
        Arrays.asList("groq", "gemini"),
        EngineSettings.readyList("groq,gemini,deepgram,openai", enabled, keys));
    // 꺼 둔 엔진은 키가 있어도 절대 포함하지 않는다.
    Set<String> onlyGroq = new LinkedHashSet<>(Collections.singletonList("groq"));
    assertEquals(
        Collections.singletonList("groq"),
        EngineSettings.readyList(EngineSettings.DEFAULT_PRIORITY, onlyGroq, keys));
    // 키가 없거나 아무 '사용'도 없으면 빈 목록.
    assertTrue(EngineSettings.readyList(EngineSettings.DEFAULT_PRIORITY, enabled, Collections.emptySet()).isEmpty());
    assertTrue(EngineSettings.readyList(EngineSettings.DEFAULT_PRIORITY, Collections.emptySet(), keys).isEmpty());
    assertTrue(EngineSettings.readyList((List<String>) null, enabled, keys).isEmpty());
  }

  @Test
  public void fallbackOrderStartsWithChosenEngineThenNextRanks() {
    Set<String> enabled = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "deepgram", "openai"));
    Set<String> keys = new LinkedHashSet<>(Arrays.asList("gemini", "deepgram"));
    assertEquals(
        Arrays.asList("gemini", "deepgram"),
        EngineSettings.fallbackOrder(
            EngineSettings.DEFAULT_PRIORITY, enabled, keys, "gemini", false));
    // 처음 고른 엔진이 우선순위 중간이어도 맨 앞에 온다.
    assertEquals(
        Arrays.asList("deepgram", "gemini"),
        EngineSettings.fallbackOrder(
            EngineSettings.DEFAULT_PRIORITY, enabled, keys, "deepgram", false));
  }

  @Test
  public void shouldFallbackForSizeLimitAndTranscriptionFailuresOnly() {
    // 용량 초과(HTTP 413)·형식 오류(incomplete)·한도·서버 오류·네트워크 실패는 다음 순위로 넘긴다.
    assertTrue(EngineSettings.shouldFallback("HTTP 413"));
    assertTrue(EngineSettings.shouldFallback("Gemini 413"));
    assertTrue(EngineSettings.shouldFallback("incomplete"));
    assertTrue(EngineSettings.shouldFallback("HTTP 429"));
    assertTrue(EngineSettings.shouldFallback("Gemini 429"));
    assertTrue(EngineSettings.shouldFallback("HTTP 500"));
    assertTrue(EngineSettings.shouldFallback("HTTP 400"));
    assertTrue(EngineSettings.shouldFallback(""));
    // 엔진을 바꿔도 해결되지 않는 파일·계정 문제는 넘기지 않는다(무한 루프 방지).
    assertFalse(EngineSettings.shouldFallback("changed"));
    assertFalse(EngineSettings.shouldFallback("proof"));
    assertFalse(EngineSettings.shouldFallback("login"));
    assertFalse(EngineSettings.shouldFallback("consent"));
    assertFalse(EngineSettings.shouldFallback("uncertain"));
    assertFalse(EngineSettings.shouldFallback("delete"));
    assertFalse(EngineSettings.shouldFallback("media"));
  }

  @Test
  public void backlogReadyEnginesReturnsRemoteRankedListOnly() {
    Set<String> keys = new LinkedHashSet<>(ALL);
    keys.add("whisper");
    Set<String> enabled = new LinkedHashSet<>(ALL);
    enabled.add("whisper");
    assertEquals(
        Arrays.asList("gemini", "groq", "deepgram", "openai"),
        BacklogPolicy.readyEngines(
            "whisper,gemini,groq,deepgram,openai", enabled, keys));
    // 1순위 Gemini가 꺼져 있으면 Groq가 1순위가 되고 Deepgram이 다음 순위로 남는다.
    Set<String> noGemini = new LinkedHashSet<>(Arrays.asList("groq", "deepgram"));
    assertEquals(
        Arrays.asList("groq", "deepgram"),
        BacklogPolicy.readyEngines(EngineSettings.DEFAULT_PRIORITY, noGemini, keys));
    // 기존 pickEngine은 그 목록의 첫 번째와 같다.
    assertEquals(
        "groq",
        BacklogPolicy.pickEngine(EngineSettings.DEFAULT_PRIORITY, noGemini, keys));
    assertTrue(
        BacklogPolicy.readyEngines(
            EngineSettings.DEFAULT_PRIORITY,
            new LinkedHashSet<>(Collections.singletonList("whisper")),
            new LinkedHashSet<>(Collections.singletonList("whisper"))).isEmpty());
  }
}

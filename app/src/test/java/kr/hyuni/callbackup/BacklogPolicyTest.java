package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class BacklogPolicyTest {
  static final String TODAY = "2026-12-22";
  static final String YESTERDAY = "2026-12-21";

  @Test
  public void capChoicesAre20_50_100AndDefaultIs50() {
    assertArrayEquals(new int[] {20, 50, 100}, BacklogPolicy.CAP_CHOICES);
    assertEquals(50, BacklogPolicy.DEFAULT_CAP);
    for (int c : BacklogPolicy.CAP_CHOICES) assertEquals(c, BacklogPolicy.sanitizeCap(c));
    assertEquals(50, BacklogPolicy.sanitizeCap(0));
    assertEquals(50, BacklogPolicy.sanitizeCap(999));
    assertEquals(50, BacklogPolicy.sanitizeCap(-20));
    assertEquals("20건", BacklogPolicy.capLabel(20));
    assertEquals("100건", BacklogPolicy.capLabel(100));
    // 천천히: 항목 사이 냉각은 15~30초, 한 번에 조금씩만.
    assertTrue(BacklogPolicy.COOLDOWN_MS >= 15000L);
    assertTrue(BacklogPolicy.COOLDOWN_MS <= 30000L);
    assertTrue(BacklogPolicy.MAX_PER_RUN >= 1);
    assertTrue(BacklogPolicy.MAX_PER_RUN <= 10);
  }

  @Test
  public void dailyCapIsEnforcedForEachChoiceAndRolloverResets() {
    for (int cap : new int[] {20, 50, 100}) {
      assertEquals(cap, BacklogPolicy.remaining(0, cap));
      assertEquals(cap - 12, BacklogPolicy.remaining(12, cap));
      assertEquals(0, BacklogPolicy.remaining(cap, cap));
      assertEquals(0, BacklogPolicy.remaining(cap + 7, cap));
      assertFalse(BacklogPolicy.capReached(cap - 1, cap));
      assertTrue(BacklogPolicy.capReached(cap, cap));
      assertTrue(
          BacklogPolicy.canRun(true, false, true, "", "", TODAY, cap - 1, cap));
      assertFalse(
          BacklogPolicy.canRun(true, false, true, "", "", TODAY, cap, cap));
    }
    // 같은 날 저장된 횟수만 오늘 몫으로 센다.
    assertEquals(12, BacklogPolicy.countForDay(TODAY, 12, TODAY));
    // 날짜가 바뀌면 어제 50건을 썼어도 오늘은 0부터.
    assertEquals(0, BacklogPolicy.countForDay(YESTERDAY, 50, TODAY));
    assertEquals(0, BacklogPolicy.countForDay("", 50, TODAY));
    assertTrue(BacklogPolicy.canRun(true, false, true, "", "", TODAY, 0, 50));
    // 오늘 0/50건 · 대기 중 → 진행 중 → 한도 도달 문구
    assertEquals(
        "오늘 0/50건 · 대기 중",
        BacklogPolicy.status(true, false, 0, 50, "", "", TODAY));
    assertEquals(
        "오늘 12/50건 · 진행 중",
        BacklogPolicy.status(true, false, 12, 50, "", "", TODAY));
    assertEquals(
        "오늘 50/50건 · 내일 이어서",
        BacklogPolicy.status(true, false, 50, 50, "", "", TODAY));
    assertEquals(
        "오늘 20/20건 · 내일 이어서",
        BacklogPolicy.status(true, false, 99, 20, "", "", TODAY));
  }

  @Test
  public void stopImmediatelyOn429And401WithStatus() {
    assertEquals(BacklogPolicy.STOP_429, BacklogPolicy.stopOnError("Gemini 429"));
    assertEquals(BacklogPolicy.STOP_429, BacklogPolicy.stopOnError("HTTP 429"));
    assertEquals(BacklogPolicy.STOP_401, BacklogPolicy.stopOnError("HTTP 401"));
    assertEquals(BacklogPolicy.STOP_401, BacklogPolicy.stopOnError("Gemini 401"));
    assertEquals(BacklogPolicy.STOP_401, BacklogPolicy.stopOnError("Gemini 403"));
    assertEquals(BacklogPolicy.STOP_NONE, BacklogPolicy.stopOnError("HTTP 500"));
    assertEquals(BacklogPolicy.STOP_NONE, BacklogPolicy.stopOnError("incomplete"));
    assertEquals(BacklogPolicy.STOP_NONE, BacklogPolicy.stopOnError(null));
    assertEquals(BacklogPolicy.STOP_NONE, BacklogPolicy.stopOnError("timeout 14290"));

    // 429는 기록한 당일에만 유효하고 다음 날 풀린다.
    assertEquals(BacklogPolicy.STOP_429, BacklogPolicy.normalizeStop("429", TODAY, TODAY));
    assertEquals(BacklogPolicy.STOP_NONE, BacklogPolicy.normalizeStop("429", TODAY, "2026-12-23"));
    assertTrue(BacklogPolicy.shouldStop("429", TODAY, TODAY));
    assertFalse(BacklogPolicy.shouldStop("429", TODAY, "2026-12-23"));
    // 401 인증 오류는 사용자가 키를 고치거나 다시 켤 때까지 유지된다.
    assertEquals(BacklogPolicy.STOP_401, BacklogPolicy.normalizeStop("401", TODAY, "2026-12-25"));
    assertTrue(BacklogPolicy.shouldStop("401", TODAY, "2026-12-25"));

    assertEquals(
        "429 한도로 오늘 중단",
        BacklogPolicy.status(true, false, 7, 50, "429", TODAY, TODAY));
    // 다음 날에는 중단 문구가 사라지고 다시 돌 수 있다.
    assertEquals(
        "오늘 0/50건 · 대기 중",
        BacklogPolicy.status(true, false, 0, 50, "429", TODAY, "2026-12-23"));
    assertTrue(BacklogPolicy.canRun(true, false, true, "429", TODAY, "2026-12-23", 0, 50));
    assertEquals(
        "인증 오류로 중단 — 키 확인",
        BacklogPolicy.status(true, false, 7, 50, "401", TODAY, TODAY));
    assertEquals(
        "인증 오류로 중단 — 키 확인",
        BacklogPolicy.status(true, false, 7, 50, "401", TODAY, "2026-12-25"));
    assertFalse(BacklogPolicy.canRun(true, false, true, "429", TODAY, TODAY, 0, 50));
    assertFalse(BacklogPolicy.canRun(true, false, true, "401", TODAY, TODAY, 0, 50));
  }

  @Test
  public void neverTreatsAudioAsUntranscribedWhenMatchingTxtExists() {
    String audio = "통화 녹음 01012345678_20261221_101010.m4a";
    Set<String> stems = new HashSet<>();
    stems.add(Transcript.stem(audio + ".txt"));
    Set<String> audioIds = new HashSet<>();
    assertTrue(BacklogPolicy.hasTranscript(audio, "audio-1", stems, audioIds));
    // 다른 이름이고 audioId 연결도 없으면 미정리로 본다.
    assertFalse(BacklogPolicy.hasTranscript("통화 녹음 다른사람_20261221_101010.m4a", "audio-2", stems, audioIds));
    // 이름이 달라도 같은 audioId를 가리키는 .txt가 있으면 이미 정리된 것.
    audioIds.add("audio-9");
    assertTrue(BacklogPolicy.hasTranscript("other.m4a", "audio-9", new HashSet<>(), audioIds));
    // 이름 매칭은 확장자만 다른 같은 stem도 같은 녹음으로 본다.
    assertTrue(
        BacklogPolicy.hasTranscript(
            "통화 녹음 01012345678_20261221_101010.mp3", "", stems, new HashSet<>()));
    assertFalse(BacklogPolicy.hasTranscript("x.m4a", "", new HashSet<>(), new HashSet<>()));
  }

  @Test
  public void enginePriorityAndDisabledEnginesAreRespected() {
    Set<String> keys = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "openai"));
    // 기본 순위: Gemini가 켜져 있고 키가 있으면 Gemini.
    Set<String> enabled = new LinkedHashSet<>(Arrays.asList("gemini", "groq"));
    assertEquals("gemini", BacklogPolicy.pickEngine(EngineSettings.DEFAULT_PRIORITY, enabled, keys));
    // 사용자가 Gemini를 끄면 키가 남아 있어도 절대 고르지 않고 다음 순위로 넘어간다.
    Set<String> geminiOff = new LinkedHashSet<>(Collections.singletonList("groq"));
    assertEquals("groq", BacklogPolicy.pickEngine(EngineSettings.DEFAULT_PRIORITY, geminiOff, keys));
    // 순위를 바꾸면 그 순위를 따른다.
    Set<String> bothOn = new LinkedHashSet<>(Arrays.asList("gemini", "groq"));
    assertEquals(
        "groq",
        BacklogPolicy.pickEngine("groq,gemini,deepgram,openai", bothOn, keys));
    // 키가 없는 엔진은 건너뛴다.
    assertEquals(
        "openai",
        BacklogPolicy.pickEngine(
            EngineSettings.DEFAULT_PRIORITY,
            new LinkedHashSet<>(Arrays.asList("gemini", "openai")),
            new LinkedHashSet<>(Collections.singletonList("openai"))));
    // 켜진 엔진이 없거나 키가 없으면 빈 값(아무것도 부르지 않음).
    assertEquals("", BacklogPolicy.pickEngine(EngineSettings.DEFAULT_PRIORITY, new HashSet<>(), keys));
    assertEquals(
        "",
        BacklogPolicy.pickEngine(
            EngineSettings.DEFAULT_PRIORITY,
            new LinkedHashSet<>(Collections.singletonList("gemini")),
            new LinkedHashSet<>(Collections.singletonList("groq"))));
    // 온디바이스 whisper만 남은 경우에도 원격 엔진으로 보내지 않는다.
    assertEquals(
        "",
        BacklogPolicy.pickEngine(
            "whisper,gemini,groq,deepgram,openai",
            new LinkedHashSet<>(Collections.singletonList("whisper")),
            new LinkedHashSet<>(Collections.singletonList("whisper"))));
  }

  @Test
  public void localOnlyModeBlocksEverythingWithZeroCalls() {
    assertFalse(
        BacklogPolicy.conditionsAllow(
            true, true, true, true, 90, true, true, 20));
    assertFalse(BacklogPolicy.canRun(true, true, true, "", "", TODAY, 0, 50));
    assertEquals(
        "로컬 전용 모드에서는 꺼져 있어요",
        BacklogPolicy.status(true, true, 0, 50, "", "", TODAY));
    // 로컬 전용 모드에서는 엔진 가드도 자동 전송을 막는다.
    assertFalse(AiGuard.autoTranscribeAllowed(true, true, "gemini", true, true));
    // 꺼져 있으면 상태 문구와 실행 모두 막힌다.
    assertFalse(BacklogPolicy.canRun(false, false, true, "", "", TODAY, 0, 50));
    assertEquals(
        BacklogPolicy.STATUS_OFF,
        BacklogPolicy.status(false, false, 0, 50, "", "", TODAY));
  }

  @Test
  public void backupConditionsGateTheRun() {
    // 기본 백업 조건: Wi-Fi + 충전 + 배터리 20% 이상.
    assertTrue(
        BacklogPolicy.conditionsAllow(true, false, true, true, 80, true, true, 20));
    assertTrue(
        BacklogPolicy.conditionsAllow(true, false, true, true, 20, true, true, 20));
    assertFalse(
        BacklogPolicy.conditionsAllow(true, false, false, true, 80, true, true, 20));
    assertFalse(
        BacklogPolicy.conditionsAllow(true, false, true, false, 80, true, true, 20));
    assertFalse(
        BacklogPolicy.conditionsAllow(true, false, true, true, 19, true, true, 20));
    // 사용자가 조건을 완화하면 그에 맞게 허용한다.
    assertTrue(
        BacklogPolicy.conditionsAllow(true, false, false, false, 5, false, false, 0));
    // 조건이 맞지 않으면 실행하지 않는다(백업 조건 대기).
    assertFalse(BacklogPolicy.canRun(true, false, false, "", "", TODAY, 0, 50));
    assertTrue(BacklogPolicy.canRun(true, false, true, "", "", TODAY, 0, 50));
  }

  @Test
  public void newestFirstOrderingAndPerRunBudget() {
    List<BacklogPolicy.Audio> in =
        Arrays.asList(
            new BacklogPolicy.Audio("a", "old.m4a", "p", 100L, 1),
            new BacklogPolicy.Audio("b", "new.m4a", "p", 300L, 1),
            new BacklogPolicy.Audio("c", "mid.m4a", "p", 200L, 1));
    List<BacklogPolicy.Audio> sorted = BacklogPolicy.newestFirst(in);
    assertEquals("b", sorted.get(0).id);
    assertEquals("c", sorted.get(1).id);
    assertEquals("a", sorted.get(2).id);
    // 같은 시각이면 이름 순으로 안정적으로 정렬한다.
    List<BacklogPolicy.Audio> tie =
        Arrays.asList(
            new BacklogPolicy.Audio("1", "b.m4a", "p", 200L, 1),
            new BacklogPolicy.Audio("2", "a.m4a", "p", 200L, 1));
    assertEquals("2", BacklogPolicy.newestFirst(tie).get(0).id);
    // 한 번 도는 예산은 남은 오늘 몫과 회당 상한 중 작은 쪽.
    assertEquals(BacklogPolicy.MAX_PER_RUN, BacklogPolicy.allowedThisRun(50, BacklogPolicy.MAX_PER_RUN));
    assertEquals(2, BacklogPolicy.allowedThisRun(2, BacklogPolicy.MAX_PER_RUN));
    assertEquals(0, BacklogPolicy.allowedThisRun(0, BacklogPolicy.MAX_PER_RUN));
    // 방금 들어온 새 녹음은 실시간 자동 정리 몫으로 남겨 두고, 시간이 지난 것만 집는다.
    long now = 1_000_000_000_000L;
    assertFalse(BacklogPolicy.oldEnough(now - 60_000L, now));
    assertFalse(BacklogPolicy.oldEnough(now - BacklogPolicy.FRESH_GRACE_MS + 1, now));
    assertTrue(BacklogPolicy.oldEnough(now - BacklogPolicy.FRESH_GRACE_MS, now));
    assertTrue(BacklogPolicy.oldEnough(0, now));
  }
}

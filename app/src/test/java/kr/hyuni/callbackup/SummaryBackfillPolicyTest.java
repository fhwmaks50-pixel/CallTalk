package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class SummaryBackfillPolicyTest {
  static final String TODAY = "2026-12-22";
  static final String YESTERDAY = "2026-12-21";
  static final String SEP = "----------------------------------------";

  static String deepgramDoc() {
    return "요약: (Deepgram 전사 · 요약 대기)\n"
        + "화자: 나 / 상대 (자동 분리 · 필요 시 앱에서 뒤집기)\n"
        + SEP
        + "\n"
        + "[00:00] 나: 여보세요\n"
        + "[00:03] 상대: 응, 무슨 일이야?\n"
        + "[00:07] 나: 내일 저녁에 시간 돼?\n";
  }

  static String validDoc() {
    return "요약: 내일 저녁 약속 시간을 물어봤어요\n"
        + "화자: 나 / 상대 (자동 분리 · 필요 시 앱에서 뒤집기)\n"
        + SEP
        + "\n"
        + "[00:00] 나: 여보세요\n"
        + "[00:03] 상대: 응, 무슨 일이야?\n";
  }

  @Test
  public void detectsPlaceholderBlankAndMissingSummaryButSkipsValid() {
    // Deepgram 배치가 남긴 자리 표시
    assertTrue(SummaryBackfillPolicy.isPlaceholder("(Deepgram 전사 · 요약 대기)"));
    assertTrue(SummaryBackfillPolicy.isPlaceholder(" (Deepgram 전사·요약 대기) "));
    assertFalse(SummaryBackfillPolicy.isPlaceholder("내일 저녁 약속 시간을 물어봤어요"));
    assertFalse(SummaryBackfillPolicy.isPlaceholder(""));
    assertTrue(SummaryBackfillPolicy.needsSummary(deepgramDoc()));
    assertTrue(SummaryBackfillPolicy.summaryNeedsFill(deepgramDoc()));
    assertEquals(
        "(Deepgram 전사 · 요약 대기)", SummaryBackfillPolicy.summaryValue(deepgramDoc()));
    assertTrue(SummaryBackfillPolicy.hasDialogue(deepgramDoc()));

    // 값이 비어 있는 '요약:' 줄
    String blank = "요약:    \n" + SEP + "\n[00:00] 나: 여보세요\n";
    assertTrue(SummaryBackfillPolicy.summaryNeedsFill(blank));
    assertTrue(SummaryBackfillPolicy.needsSummary(blank));
    assertFalse(SummaryBackfillPolicy.isPlaceholder("    "));

    // '요약:' 줄 자체가 없는 헤더
    String missing = "화자: 나 / 상대\n" + SEP + "\n[00:00] 나: 여보세요\n";
    assertTrue(SummaryBackfillPolicy.summaryNeedsFill(missing));
    assertTrue(SummaryBackfillPolicy.needsSummary(missing));
    assertEquals("", SummaryBackfillPolicy.summaryValue(missing));

    // 헤더 없이 구분선부터 시작하는 파일도 '요약:' 줄이 빠진 것으로 본다.
    String noHeader = SEP + "\n[00:00] 상대: 여보세요\n";
    assertTrue(SummaryBackfillPolicy.needsSummary(noHeader));
    assertEquals("", SummaryBackfillPolicy.summaryValue(noHeader));

    // 이미 유효한 요약이 있으면 절대 건드리지 않는다.
    assertFalse(SummaryBackfillPolicy.isPlaceholder("내일 저녁 약속 시간을 물어봤어요"));
    assertFalse(SummaryBackfillPolicy.summaryNeedsFill(validDoc()));
    assertFalse(SummaryBackfillPolicy.needsSummary(validDoc()));
    assertEquals("내일 저녁 약속 시간을 물어봤어요", SummaryBackfillPolicy.summaryValue(validDoc()));

    // 구분선이 없으면 형식을 알 수 없으니 건드리지 않는다.
    String noSeparator =
        "요약: (Deepgram 전사 · 요약 대기)\n[00:00] 나: 여보세요\n";
    assertFalse(SummaryBackfillPolicy.hasSeparator(noSeparator));
    assertFalse(SummaryBackfillPolicy.summaryNeedsFill(noSeparator));
    assertFalse(SummaryBackfillPolicy.needsSummary(noSeparator));

    // 대화가 비어 있으면 요약할 내용이 없다.
    String emptyDialogue = "요약: (Deepgram 전사 · 요약 대기)\n" + SEP + "\n";
    assertTrue(SummaryBackfillPolicy.summaryNeedsFill(emptyDialogue));
    assertFalse(SummaryBackfillPolicy.hasDialogue(emptyDialogue));
    assertFalse(SummaryBackfillPolicy.needsSummary(emptyDialogue));
  }

  @Test
  public void replacesOnlySummaryLineAndPreservesBodyByteForByte() {
    String doc = deepgramDoc();
    String summary = "내일 저녁 약속 시간을 정했어요";
    String updated = SummaryBackfillPolicy.replaceSummary(doc, summary);

    // '요약:' 줄만 바뀌고, '화자:' 줄·구분선·그 아래 모든 대화는 그대로다.
    String[] before = doc.split("\n", -1);
    String[] after = updated.split("\n", -1);
    assertEquals(before.length, after.length);
    assertEquals("요약: " + summary, after[0]);
    for (int i = 1; i < before.length; i++) assertEquals(before[i], after[i]);
    assertEquals(SummaryBackfillPolicy.bodyOf(doc), SummaryBackfillPolicy.bodyOf(updated));
    assertTrue(updated.contains("화자: 나 / 상대 (자동 분리 · 필요 시 앱에서 뒤집기)\n" + SEP + "\n"));
    assertFalse(updated.contains("요약 대기"));

    // 비어 있는 '요약:' 줄도 같은 자리에서 바뀐다.
    String blank = "요약:    \n" + SEP + "\n[00:00] 나: 여보세요\n";
    String filled = SummaryBackfillPolicy.replaceSummary(blank, summary);
    assertEquals("요약: " + summary + "\n" + SEP + "\n[00:00] 나: 여보세요\n", filled);
    assertEquals(SummaryBackfillPolicy.bodyOf(blank), SummaryBackfillPolicy.bodyOf(filled));

    // '요약:' 줄이 없으면 헤더 맨 위에 한 줄만 더하고, 기존 헤더·본문은 그대로 둔다.
    String missing = "화자: 나 / 상대\n" + SEP + "\n[00:00] 나: 여보세요\n[00:02] 상대: 응\n";
    String inserted = SummaryBackfillPolicy.replaceSummary(missing, summary);
    assertEquals("요약: " + summary + "\n" + missing, inserted);
    assertEquals(SummaryBackfillPolicy.bodyOf(missing), SummaryBackfillPolicy.bodyOf(inserted));

    // BOM이 있는 파일은 BOM을 첫 글자로 유지한다.
    String bom = "\ufeff" + deepgramDoc();
    String bomUpdated = SummaryBackfillPolicy.replaceSummary(bom, summary);
    assertTrue(bomUpdated.startsWith("\ufeff요약: " + summary + "\n"));
    assertEquals(SummaryBackfillPolicy.bodyOf(bom), SummaryBackfillPolicy.bodyOf(bomUpdated));

    // CRLF 파일은 CRLF와 본문을 그대로 유지한다.
    String crlf =
        "요약: (Deepgram 전사 · 요약 대기)\r\n"
            + "화자: 나 / 상대\r\n"
            + SEP
            + "\r\n[00:00] 나: 여보세요\r\n[00:02] 상대: 응\r\n";
    String crlfUpdated = SummaryBackfillPolicy.replaceSummary(crlf, summary);
    assertTrue(crlfUpdated.startsWith("요약: " + summary + "\r\n화자: 나 / 상대\r\n"));
    assertEquals(SummaryBackfillPolicy.bodyOf(crlf), SummaryBackfillPolicy.bodyOf(crlfUpdated));
    assertFalse(crlfUpdated.replace("\r\n", "").contains("\n"));

    // 구분선이 없거나 요약이 비면 원문 그대로 돌려준다.
    String noSeparator = "요약: (Deepgram 전사 · 요약 대기)\n[00:00] 나: 여보세요\n";
    assertEquals(noSeparator, SummaryBackfillPolicy.replaceSummary(noSeparator, summary));
    assertEquals(doc, SummaryBackfillPolicy.replaceSummary(doc, ""));
    assertEquals(doc, SummaryBackfillPolicy.replaceSummary(doc, "(Deepgram 전사 · 요약 대기)"));
  }

  @Test
  public void parsesModelReplyIntoOneCleanLine() {
    assertEquals("엄마와 저녁 약속", SummaryBackfillPolicy.parseReply("요약: \"엄마와 저녁 약속\""));
    assertEquals("엄마와 저녁 약속", SummaryBackfillPolicy.parseReply("엄마와 저녁 약속"));
    assertEquals("오늘 통화 요약", SummaryBackfillPolicy.parseReply("```\n**오늘 통화 요약**\n```"));
    assertEquals("내일 저녁 약속", SummaryBackfillPolicy.parseReply("**요약:** 내일 저녁 약속"));
    assertEquals(
        "아빠가 내일 병원에 간다고 했어요",
        SummaryBackfillPolicy.parseReply("- 아빠가 내일 병원에 간다고 했어요"));
    // 첫 줄만 남기고 줄바꿈·따옴표·설명을 걷어 낸다.
    assertEquals(
        "내일 저녁 약속 시간을 정했어요",
        SummaryBackfillPolicy.parseReply("요약: ‘내일 저녁 약속 시간을 정했어요’\n설명입니다."));
    assertEquals("", SummaryBackfillPolicy.parseReply(null));
    assertEquals("", SummaryBackfillPolicy.parseReply("   "));
    // 자리 표시가 그대로 돌아오면 요약으로 쓰지 않는다.
    assertEquals("", SummaryBackfillPolicy.parseReply("(Deepgram 전사 · 요약 대기)"));
    // 60자 안팎으로 자른다.
    String longReply = "가".repeat(120);
    String cut = SummaryBackfillPolicy.parseReply(longReply);
    assertTrue(cut.length() <= SummaryBackfillPolicy.MAX_SUMMARY_CHARS);
    assertTrue(cut.endsWith("…"));
  }

  @Test
  public void sendsOnlyTranscriptTextToAi() {
    String doc = deepgramDoc();
    String sent = SummaryBackfillPolicy.transcriptForAi(doc);
    // 오디오·헤더(자리 표시)는 보내지 않고 구분선 아래 대화만 보낸다.
    assertFalse(sent.contains("요약 대기"));
    assertFalse(sent.contains("화자:"));
    assertTrue(sent.startsWith("[00:00] 나: 여보세요"));
    assertEquals(SummaryBackfillPolicy.bodyOf(doc).trim(), sent);

    String huge = "요약: (Deepgram 전사 · 요약 대기)\n" + SEP + "\n" + "가".repeat(50000);
    String limited = SummaryBackfillPolicy.transcriptForAi(huge);
    assertTrue(limited.length() <= SummaryBackfillPolicy.MAX_INPUT_CHARS + 20);
    assertTrue(limited.endsWith("(뒤 생략)"));

    String system = SummaryBackfillPolicy.systemPrompt(PromptConfig.defaults());
    assertTrue(system.contains("요약"));
    assertTrue(system.contains("60자"));
    assertTrue(system.contains("한 줄"));
  }

  @Test
  public void stopsImmediatelyOn429And401WithStatus() {
    assertEquals(SummaryBackfillPolicy.STOP_429, SummaryBackfillPolicy.stopOnError("Gemini 429"));
    assertEquals(SummaryBackfillPolicy.STOP_429, SummaryBackfillPolicy.stopOnError("HTTP 429"));
    assertEquals(SummaryBackfillPolicy.STOP_401, SummaryBackfillPolicy.stopOnError("HTTP 401"));
    assertEquals(SummaryBackfillPolicy.STOP_401, SummaryBackfillPolicy.stopOnError("Gemini 401"));
    assertEquals(SummaryBackfillPolicy.STOP_401, SummaryBackfillPolicy.stopOnError("Gemini 403"));
    assertEquals(SummaryBackfillPolicy.STOP_401, SummaryBackfillPolicy.stopOnError("HTTP 403"));
    assertEquals(SummaryBackfillPolicy.STOP_NONE, SummaryBackfillPolicy.stopOnError("HTTP 500"));
    assertEquals(SummaryBackfillPolicy.STOP_NONE, SummaryBackfillPolicy.stopOnError("incomplete"));
    assertEquals(SummaryBackfillPolicy.STOP_NONE, SummaryBackfillPolicy.stopOnError(null));

    // 429는 기록한 당일에만 유효하고 다음 날 자동으로 풀린다.
    assertEquals(
        SummaryBackfillPolicy.STOP_429,
        SummaryBackfillPolicy.normalizeStop("429", TODAY, TODAY));
    assertEquals(
        SummaryBackfillPolicy.STOP_NONE,
        SummaryBackfillPolicy.normalizeStop("429", TODAY, "2026-12-23"));
    assertTrue(SummaryBackfillPolicy.shouldStop("429", TODAY, TODAY));
    assertFalse(SummaryBackfillPolicy.shouldStop("429", TODAY, "2026-12-23"));
    // 401/403 인증 오류는 사용자가 키를 고치거나 다시 켤 때까지 유지된다.
    assertEquals(
        SummaryBackfillPolicy.STOP_401,
        SummaryBackfillPolicy.normalizeStop("401", TODAY, "2026-12-25"));
    assertTrue(SummaryBackfillPolicy.shouldStop("401", TODAY, "2026-12-25"));

    assertEquals(
        "429 한도로 오늘 중단",
        SummaryBackfillPolicy.status(true, false, 7, "429", TODAY, TODAY));
    assertEquals(
        "요약 채우기: 오늘 0건 · 대기 중",
        SummaryBackfillPolicy.status(true, false, 0, "429", TODAY, "2026-12-23"));
    assertEquals(
        "인증 오류로 중단 — 키 확인",
        SummaryBackfillPolicy.status(true, false, 7, "401", TODAY, TODAY));
    assertEquals(
        "인증 오류로 중단 — 키 확인",
        SummaryBackfillPolicy.status(true, false, 7, "401", TODAY, "2026-12-25"));

    assertFalse(
        SummaryBackfillPolicy.canRun(true, false, true, "429", TODAY, TODAY, 0));
    assertFalse(
        SummaryBackfillPolicy.canRun(true, false, true, "401", TODAY, TODAY, 0));
    assertTrue(
        SummaryBackfillPolicy.canRun(true, false, true, "429", TODAY, "2026-12-23", 0));
  }

  @Test
  public void respectsEnginePriorityAndDisabledEngines() {
    Set<String> keys = new LinkedHashSet<>(Arrays.asList("gemini", "groq", "openai", "deepgram"));
    // 기본 순위: Gemini가 켜져 있고 키가 있으면 Gemini.
    Set<String> enabled = new LinkedHashSet<>(Arrays.asList("gemini", "groq"));
    assertEquals(
        "gemini",
        SummaryBackfillPolicy.pickEngine(EngineSettings.DEFAULT_PRIORITY, enabled, keys));
    // 사용자가 Gemini를 끄면 키가 남아 있어도 절대 고르지 않고 다음 순위로 넘어간다.
    Set<String> geminiOff = new LinkedHashSet<>(Collections.singletonList("groq"));
    assertEquals(
        "groq",
        SummaryBackfillPolicy.pickEngine(EngineSettings.DEFAULT_PRIORITY, geminiOff, keys));
    // 순위를 바꾸면 그 순위를 따른다.
    Set<String> bothOn = new LinkedHashSet<>(Arrays.asList("gemini", "groq"));
    assertEquals(
        "groq",
        SummaryBackfillPolicy.pickEngine("groq,gemini,deepgram,openai", bothOn, keys));
    // 키가 없는 엔진은 건너뛴다.
    assertEquals(
        "openai",
        SummaryBackfillPolicy.pickEngine(
            EngineSettings.DEFAULT_PRIORITY,
            new LinkedHashSet<>(Arrays.asList("gemini", "openai")),
            new LinkedHashSet<>(Collections.singletonList("openai"))));
    // Deepgram은 전사 전용이라 글이 오가는 요약 엔진으로 고르지 않는다.
    assertFalse(SummaryBackfillPolicy.isSummaryEngine(EngineSettings.DEEPGRAM));
    assertFalse(SummaryBackfillPolicy.isSummaryEngine(EngineSettings.WHISPER));
    assertTrue(SummaryBackfillPolicy.isSummaryEngine(EngineSettings.GEMINI));
    assertTrue(SummaryBackfillPolicy.isSummaryEngine(EngineSettings.GROQ));
    assertTrue(SummaryBackfillPolicy.isSummaryEngine(EngineSettings.OPENAI));
    assertEquals(
        "",
        SummaryBackfillPolicy.pickEngine(
            EngineSettings.DEFAULT_PRIORITY,
            new LinkedHashSet<>(Collections.singletonList("deepgram")),
            new LinkedHashSet<>(Collections.singletonList("deepgram"))));
    // whisper만 남은 경우에도 원격 전송하지 않는다.
    assertEquals(
        "",
        SummaryBackfillPolicy.pickEngine(
            "whisper,gemini,groq,deepgram,openai",
            new LinkedHashSet<>(Collections.singletonList("whisper")),
            new LinkedHashSet<>(Collections.singletonList("whisper"))));
    // 켜진 엔진이 없거나 키가 없으면 빈 값(아무것도 부르지 않음).
    assertEquals(
        "",
        SummaryBackfillPolicy.pickEngine(
            EngineSettings.DEFAULT_PRIORITY, new HashSet<>(), keys));
    assertEquals(
        "",
        SummaryBackfillPolicy.pickEngine(
            EngineSettings.DEFAULT_PRIORITY,
            new LinkedHashSet<>(Collections.singletonList("gemini")),
            new LinkedHashSet<>(Collections.singletonList("groq"))));
  }

  @Test
  public void localOnlyModeIsHardBlockedWithZeroCalls() {
    assertFalse(
        SummaryBackfillPolicy.conditionsAllow(
            true, true, true, true, 90, true, true, 20));
    assertFalse(SummaryBackfillPolicy.canRun(true, true, true, "", "", TODAY, 0));
    assertEquals(
        "로컬 전용 모드에서는 꺼져 있어요",
        SummaryBackfillPolicy.status(true, true, 0, "", "", TODAY));
    // 로컬 전용 모드에서는 엔진 가드도 자동 전송을 막는다.
    assertFalse(AiGuard.autoTranscribeAllowed(true, true, "gemini", true, true));
    // 꺼져 있으면 상태 문구와 실행 모두 막힌다.
    assertFalse(SummaryBackfillPolicy.canRun(false, false, true, "", "", TODAY, 0));
    assertEquals(
        SummaryBackfillPolicy.STATUS_OFF,
        SummaryBackfillPolicy.status(false, false, 0, "", "", TODAY));
  }

  @Test
  public void skipsPendingLocalEditsAndEditStampChanges() {
    // 로컬 편집이 Drive로 아직 올라가지 않았으면 건드리지 않는다.
    assertTrue(SummaryBackfillPolicy.skipForLocalEdit(true, 0, 0));
    // 응답을 기다리는 동안 사용자가 고쳐 편집 버전이 올라가도 건드리지 않는다.
    assertTrue(SummaryBackfillPolicy.skipForLocalEdit(false, 3, 4));
    // 대기 편집도 없고 편집 버전도 그대로면 진행한다.
    assertFalse(SummaryBackfillPolicy.skipForLocalEdit(false, 3, 3));
  }

  @Test
  public void runsGentlyWithPerRunBudgetAndDailyCap() {
    // 한 번에 10건 내외, 항목 사이 10~30초 냉각.
    assertTrue(SummaryBackfillPolicy.MAX_PER_RUN >= 1);
    assertTrue(SummaryBackfillPolicy.MAX_PER_RUN <= 20);
    assertTrue(SummaryBackfillPolicy.COOLDOWN_MS >= 10000L);
    assertTrue(SummaryBackfillPolicy.COOLDOWN_MS <= 30000L);
    assertEquals(
        SummaryBackfillPolicy.MAX_PER_RUN,
        SummaryBackfillPolicy.allowedThisRun(100, SummaryBackfillPolicy.MAX_PER_RUN));
    assertEquals(2, SummaryBackfillPolicy.allowedThisRun(2, SummaryBackfillPolicy.MAX_PER_RUN));
    assertEquals(0, SummaryBackfillPolicy.allowedThisRun(0, SummaryBackfillPolicy.MAX_PER_RUN));

    // 같은 날 저장된 횟수만 오늘 몫으로 센다.
    assertEquals(12, SummaryBackfillPolicy.countForDay(TODAY, 12, TODAY));
    assertEquals(0, SummaryBackfillPolicy.countForDay(YESTERDAY, 50, TODAY));
    assertEquals(0, SummaryBackfillPolicy.countForDay("", 50, TODAY));

    int cap = SummaryBackfillPolicy.DAILY_CAP;
    assertTrue(cap >= 20);
    assertEquals(cap, SummaryBackfillPolicy.remaining(0));
    assertEquals(cap - 12, SummaryBackfillPolicy.remaining(12));
    assertEquals(0, SummaryBackfillPolicy.remaining(cap + 5));
    assertTrue(SummaryBackfillPolicy.canRun(true, false, true, "", "", TODAY, cap - 1));
    assertFalse(SummaryBackfillPolicy.canRun(true, false, true, "", "", TODAY, cap));

    // 토글 아래 한 줄 상태 문구.
    assertEquals(
        "요약 채우기: 오늘 0건 · 대기 중",
        SummaryBackfillPolicy.status(true, false, 0, "", "", TODAY));
    assertEquals(
        "요약 채우기: 오늘 12건 · 진행 중",
        SummaryBackfillPolicy.status(true, false, 12, "", "", TODAY));
    assertEquals(
        "요약 채우기: 오늘 " + cap + "건 · 내일 이어서",
        SummaryBackfillPolicy.status(true, false, cap, "", "", TODAY));
  }

  @Test
  public void backupConditionsGateTheRun() {
    // 기본 백업 조건: Wi-Fi + 충전 + 배터리 20% 이상.
    assertTrue(
        SummaryBackfillPolicy.conditionsAllow(true, false, true, true, 80, true, true, 20));
    assertTrue(
        SummaryBackfillPolicy.conditionsAllow(true, false, true, true, 20, true, true, 20));
    assertFalse(
        SummaryBackfillPolicy.conditionsAllow(true, false, false, true, 80, true, true, 20));
    assertFalse(
        SummaryBackfillPolicy.conditionsAllow(true, false, true, false, 80, true, true, 20));
    assertFalse(
        SummaryBackfillPolicy.conditionsAllow(true, false, true, true, 19, true, true, 20));
    // 사용자가 조건을 완화하면 그에 맞게 허용한다.
    assertTrue(
        SummaryBackfillPolicy.conditionsAllow(true, false, false, false, 5, false, false, 0));
    // 조건이 맞지 않으면 실행하지 않는다(백업 조건 대기).
    assertFalse(SummaryBackfillPolicy.canRun(true, false, false, "", "", TODAY, 0));
    assertTrue(SummaryBackfillPolicy.canRun(true, false, true, "", "", TODAY, 0));
  }
}

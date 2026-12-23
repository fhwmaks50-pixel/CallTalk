package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class FullRetranscribeTest {
  @Test
  public void autoCorrectAndBriefingShareLocalAndEngineGuards() {
    // 로컬 전용 모드에서는 자동 전송 금지
    assertFalse(FullRetranscribe.autoCorrectAllowed(true, true, "gemini", true, true));
    assertFalse(FullRetranscribe.briefingAllowed(true, true, "gemini", true, true));
    // 오프라인 금지
    assertFalse(FullRetranscribe.autoCorrectAllowed(false, false, "gemini", true, true));
    assertFalse(FullRetranscribe.briefingAllowed(false, false, "gemini", true, true));
    // 꺼 둔 엔진 금지
    assertFalse(FullRetranscribe.autoCorrectAllowed(false, true, "gemini", false, true));
    assertFalse(FullRetranscribe.briefingAllowed(false, true, "gemini", false, true));
    // 키 없음 금지
    assertFalse(FullRetranscribe.autoCorrectAllowed(false, true, "gemini", true, false));
    assertFalse(FullRetranscribe.briefingAllowed(false, true, "openai", true, false));
    // 엔진 미선택 금지
    assertFalse(FullRetranscribe.autoCorrectAllowed(false, true, "", true, true));
    assertFalse(FullRetranscribe.briefingAllowed(false, true, null, true, true));
    // 정상: 켜 둔 엔진+G 키+온라인+로컬 아님 → 허용(교정은 Gemini, 브리핑은 선택된 글 전용 엔진)
    assertTrue(FullRetranscribe.autoCorrectAllowed(false, true, "gemini", true, true));
    assertTrue(FullRetranscribe.briefingAllowed(false, true, "openai", true, true));
  }

  @Test
  public void contextCorrectOnDraftAppliesConfidentTypoAndKeepsNumberPending() {
    List<LiveTranscriber.Line> lines =
        Arrays.asList(
            new LiveTranscriber.Line(3000, "나", "안녕하세여 예약 확인할게여"),
            new LiveTranscriber.Line(8000, "화자 1", "삼만원 입금했어요"));
    String draft = LiveTranscriber.buildDraft(lines);
    List<ContextCorrect.Change> changes =
        Arrays.asList(
            new ContextCorrect.Change("안녕하세여", "안녕하세요", "오타", false),
            new ContextCorrect.Change("삼만원", "3만원", "숫자 변경", false));
    ContextCorrect.Result res = ContextCorrect.apply(draft, changes);
    // 확실한 오타는 조용히 적용
    assertTrue(res.changed());
    assertTrue(res.text.contains("[00:03] 나: 안녕하세요 예약 확인할게여"));
    // 숫자가 바뀌는 교정은 확인 제안으로만 남긴다
    assertEquals(1, res.pending.size());
    assertEquals("삼만원", res.pending.get(0).before);
    assertTrue(res.text.contains("[00:08] 화자 1: 삼만원 입금했어요"));
    // 저장 형식(요약 헤더·구분선·[MM:SS] 화자:) 유지
    assertTrue(res.text.startsWith("요약: 실시간 녹음 초안\n" + Transcript.SEPARATOR_LINE + "\n"));
  }

  @Test
  public void titleOfUsesAudioFileNameStem() {
    assertEquals("20261223_153022", FullRetranscribe.titleOf(new java.io.File("/tmp/20261223_153022.m4a")));
    assertEquals("", FullRetranscribe.titleOf(null));
  }

  @Test
  public void tooShortForAutoTranscribeGuard() {
    // 길이를 확인하지 못했으면(<=0) 막지 않는다.
    assertFalse(FullRetranscribe.tooShortForAutoTranscribe(0));
    assertFalse(FullRetranscribe.tooShortForAutoTranscribe(-1));
    // 0 < 길이 < 3000ms 이면 자동 전사를 건너뛴다.
    assertTrue(FullRetranscribe.tooShortForAutoTranscribe(1));
    assertTrue(FullRetranscribe.tooShortForAutoTranscribe(2999));
    assertFalse(FullRetranscribe.tooShortForAutoTranscribe(3000));
    assertFalse(FullRetranscribe.tooShortForAutoTranscribe(60000));
  }

  @Test
  public void shortDurationGuardAppliesOnlyToAutomaticPath() {
    // 자동 경로만 3초 미만을 건너뛴다. 사용자가 고른 수동 다시 정리는 막지 않는다.
    assertTrue(FullRetranscribe.skipAutoForDuration(true, 2000));
    assertFalse(FullRetranscribe.skipAutoForDuration(false, 2000));
    assertFalse(FullRetranscribe.skipAutoForDuration(true, 0));
    assertFalse(FullRetranscribe.skipAutoForDuration(true, 3000));
    assertFalse(FullRetranscribe.skipAutoForDuration(false, 0));
  }

  @Test
  public void autoTranscribeGuardBlocksTwoSecondCallHallucination() {
    // 2초 통화(실제 00:01)인데 00:27까지 가짜 대화가 생긴 경우.
    String raw =
        "요약: (자동 전사)\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 어, 은수야. 나 엄마야.\n"
            + "[00:27] 상대: 응 엄마\n";
    long durationMs = 2000;
    assertTrue(FullRetranscribe.tooShortForAutoTranscribe(durationMs));
    String filtered = FullRetranscribe.filterTranscript(raw, durationMs);
    // 실제 길이 2초 + 여유 2초 = 4초를 넘는 00:27 가짜 줄은 지운다.
    assertFalse(filtered.contains("[00:27]"));
    assertTrue(filtered.contains("[00:01] 나: 어, 은수야. 나 엄마야."));
    // 실제 길이+여유보다 뒤 시각 줄만 있으면 빈 결과가 되어 저장하지 않는다.
    String lateOnly =
        "요약: (자동 전사)\n" + Transcript.SEPARATOR_LINE + "\n[00:27] 상대: 응 엄마\n";
    String empty = FullRetranscribe.filterTranscript(lateOnly, durationMs);
    assertEquals("", empty);
    assertTrue(FullRetranscribe.emptyAfterFilter(empty));
  }

  @Test
  public void autoTranscribeGuardKeepsRealLinesAndDropsLateHallucination() {
    String raw =
        "요약: 짧은 통화\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 여보세요\n"
            + "[00:03] 상대: 네\n"
            + "[00:27] 상대: 가짜 대화\n";
    long durationMs = 3500;
    assertFalse(FullRetranscribe.tooShortForAutoTranscribe(durationMs));
    String filtered = FullRetranscribe.filterTranscript(raw, durationMs);
    assertTrue(filtered.contains("[00:01] 나: 여보세요"));
    assertTrue(filtered.contains("[00:03] 상대: 네"));
    assertFalse(filtered.contains("[00:27]"));
    assertFalse(FullRetranscribe.emptyAfterFilter(filtered));
    assertEquals(2, new Transcript(filtered).lines.size());
  }

  @Test
  public void autoTranscribeGuardLeavesUnknownDurationUntouched() {
    String raw = "요약: 메모\n" + Transcript.SEPARATOR_LINE + "\n[05:00] 나: 그대로\n";
    assertEquals(raw, FullRetranscribe.filterTranscript(raw, 0));
    assertEquals(raw, FullRetranscribe.filterTranscript(raw, -1));
    assertFalse(FullRetranscribe.emptyAfterFilter(raw));
    assertTrue(FullRetranscribe.emptyAfterFilter("   "));
    assertTrue(FullRetranscribe.emptyAfterFilter(null));
  }
}

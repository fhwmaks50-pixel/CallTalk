package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ContextPendingPreviewTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void parsesMinuteSecondTimestampFromProposalText() {
    assertEquals(7000L, ContextPending.timestampMs("[00:07] 나: 따리 누를게?"));
    assertEquals(754000L, ContextPending.timestampMs("원문 [12:34] 뒤"));
    assertEquals(65000L, ContextPending.timestampMs("[01:05] 상대: 어."));
    assertEquals(-1L, ContextPending.timestampMs("시각 없는 제안"));
    assertEquals(-1L, ContextPending.timestampMs(""));
    assertEquals(-1L, ContextPending.timestampMs(null));
  }

  @Test
  public void parsesHourMinuteSecondTimestamp() {
    assertEquals(3725000L, ContextPending.timestampMs("[1:02:05] 나: ..."));
    assertEquals(3600000L, ContextPending.timestampMs("[01:00:00] 상대: ..."));
  }

  @Test
  public void ignoresMalformedTimestamps() {
    assertEquals(-1L, ContextPending.timestampMs("[aa:bb]"));
    assertEquals(-1L, ContextPending.timestampMs("[00:99]"));
    assertEquals(-1L, ContextPending.timestampMs("[00:07"));
  }

  @Test
  public void previewStartsTwoSecondsBeforeAndNeverBelowZero() {
    assertEquals(5000L, ContextPending.previewStartMs("[00:07] 나: 따리", ""));
    assertEquals(0L, ContextPending.previewStartMs("[00:00] 나: 음.", ""));
    assertEquals(0L, ContextPending.previewStartMs("[00:00:00] 나: 음.", ""));
    assertEquals(0L, ContextPending.previewStartMs("[00:02] 나: 음.", ""));
    assertEquals(1000L, ContextPending.previewStartMs("[00:03] 나: 음.", ""));
  }

  @Test
  public void fallsBackToAfterWhenBeforeHasNoTimestamp() {
    assertEquals(7000L, ContextPending.previewStartMs("따리 누를게?", "[00:09] 나: 따 끊을게?"));
    // before에 시각이 있으면 after보다 before를 먼저 쓴다.
    assertEquals(5000L, ContextPending.previewStartMs("[00:07] 나: 따리", "[00:20] 나: 따"));
    assertEquals(-1L, ContextPending.previewStartMs("따리", "따 끊을게?"));
    assertEquals(-1L, ContextPending.previewStartMs(null, null));
  }

  @Test
  public void buttonTextShowsTimestampOrNullWhenMissing() {
    assertEquals("▶ 00:07 듣기", ContextPending.previewButtonText("[00:07] 나: 따리", ""));
    assertEquals("▶ 00:09 듣기", ContextPending.previewButtonText("따리", "[00:09] 나: 따"));
    assertEquals("▶ 12:34 듣기", ContextPending.previewButtonText("원문 [12:34] 뒤", ""));
    assertNull(ContextPending.previewButtonText("따리", "따 끊을게?"));
  }

  // ── v1.2.5: 시각 표기가 없는 짧은 구절 제안도 전사문 본문에서 시각을 역추적한다 ──

  static final String RAW =
      "요약: 샘플 식당 나와 통화\n"
          + "길이: 03:20\n"
          + Transcript.SEPARATOR_LINE
          + "\n[00:03] 상대: 여보세요?\n"
          + "[00:12] 나: 샘플 식당 맞아?\n"
          + "[01:05] 상대: 네, 그렇습니다.";

  @Test
  public void findsMinuteSecondStampFromTranscriptBody() {
    assertEquals(12000L, ContextPending.rawTimestampMs(RAW, "샘플 식당"));
    assertEquals(10000L, ContextPending.previewStartMs("샘플 식당", "", RAW));
    assertEquals("▶ 00:12 듣기", ContextPending.previewButtonText("샘플 식당", "", RAW));
    assertEquals(20000L, ContextPending.previewEndMs(ContextPending.previewStartMs("샘플 식당", "", RAW)));
  }

  @Test
  public void findsHourMinuteSecondStampFromTranscriptBody() {
    String raw =
        "요약: 테스트\n"
            + Transcript.SEPARATOR_LINE
            + "\n[1:02:05] 나: 샘플 식당 맞아?\n[1:02:30] 상대: 네.";
    assertEquals(3725000L, ContextPending.rawTimestampMs(raw, "샘플 식당"));
    assertEquals(3723000L, ContextPending.previewStartMs("샘플 식당", "", raw));
    assertEquals(3733000L, ContextPending.previewEndMs(3723000L));
  }

  @Test
  public void rawLookupIgnoresWhitespaceDifferences() {
    assertEquals(12000L, ContextPending.rawTimestampMs(RAW, "샘플식당"));
    assertEquals(12000L, ContextPending.rawTimestampMs(RAW, "샘플  식당"));
    assertEquals(12000L, ContextPending.rawTimestampMs(RAW, "  샘플 식당 "));
    assertEquals(12000L, ContextPending.rawTimestampMs(RAW, "샘플\t식당"));
    String spaced =
        Transcript.SEPARATOR_LINE + "\n[00:20] 상대: 샘플  식당 맞아요.";
    assertEquals(20000L, ContextPending.rawTimestampMs(spaced, "샘플 식당"));
  }

  @Test
  public void rawLookupReturnsMinusOneWhenBodyHasNoMatch() {
    // 헤더(요약)에만 있는 말은 대화 시각을 찾을 수 없다.
    assertEquals(-1L, ContextPending.rawTimestampMs(RAW, "통화"));
    assertEquals(-1L, ContextPending.rawTimestampMs(RAW, "없는 말"));
    assertEquals(-1L, ContextPending.rawTimestampMs(RAW, ""));
    assertEquals(-1L, ContextPending.rawTimestampMs(RAW, null));
    assertEquals(-1L, ContextPending.rawTimestampMs(null, "샘플 식당"));
    assertEquals(-1L, ContextPending.previewStartMs("없는 말", "", RAW));
    assertNull(ContextPending.previewButtonText("없는 말", "", RAW));
  }

  @Test
  public void rawLookupSkipsLinesWithoutLeadingStamp() {
    String raw =
        Transcript.SEPARATOR_LINE
            + "\n나: [00:09] 잠깐만\n"
            + "[00:20] 나: 잠깐만 기다려.";
    // 줄 앞머리에 시각이 붙은 대화 줄만 본다. 본문 안의 [00:09]는 줄 시각이 아니다.
    assertEquals(20000L, ContextPending.rawTimestampMs(raw, "잠깐만"));
  }

  @Test
  public void rawLookupPrefersBodyMatchOverEarlierSpeakerLabel() {
    String raw =
        Transcript.SEPARATOR_LINE
            + "\n[00:05] 나: 어.\n"
            + "[00:20] 상대: 나 좋아.";
    // 첫 줄은 화자 라벨('나:')에만 걸리고, 둘째 줄 본문에 실제로 있다.
    assertEquals(20000L, ContextPending.rawTimestampMs(raw, "나"));
    // 화자 라벨까지 포함한 말은 라벨 쪽에서도 찾을 수 있다.
    assertEquals(5000L, ContextPending.rawTimestampMs(raw, "나: 어"));
  }

  @Test
  public void rawLookupWorksWithoutHeaderSeparator() {
    assertEquals(4000L, ContextPending.rawTimestampMs("[00:04] 나: 샘플 식당", "샘플 식당"));
  }

  @Test
  public void explicitStampInProposalWinsOverTranscriptBody() {
    String raw = Transcript.SEPARATOR_LINE + "\n[00:30] 나: 따리 누를게?";
    assertEquals(5000L, ContextPending.previewStartMs("[00:07] 나: 따리", "", raw));
    assertEquals("▶ 00:07 듣기", ContextPending.previewButtonText("[00:07] 나: 따리", "", raw));
    // before·after 모두 시각이 없으면 raw 본문의 [00:30]을 쓴다.
    assertEquals(28000L, ContextPending.previewStartMs("따리", "따", raw));
  }

  @Test
  public void previewRangeIsTenSecondsFromTwoSecondsBefore() {
    assertEquals(12000L, ContextPending.previewTimestampMs("샘플 식당", "", RAW));
    long start = ContextPending.previewStartMs("샘플 식당", "", RAW);
    assertEquals(10000L, start);
    assertEquals(20000L, ContextPending.previewEndMs(start));
    // 시작이 0으로 잘려도 재생 길이는 10초 그대로다.
    assertEquals(10000L, ContextPending.previewEndMs(ContextPending.previewStartMs("[00:01] 나: 음.", "")));
    assertEquals(10000L, ContextPending.PREVIEW_LENGTH_MS);
    assertEquals(2000L, ContextPending.PREVIEW_LEAD_MS);
    assertEquals(-1L, ContextPending.previewEndMs(-1L));
  }

  @Test
  public void pruneRemovesSuggestionsWhoseOriginalTextIsGone() throws Exception {
    File f = new File(tmp.getRoot(), ContextPending.FILE);
    List<ContextCorrect.Change> changes =
        Arrays.asList(
            new ContextCorrect.Change("[00:07] 나: 따리 누를게?", "[00:07] 나: 따 끊을게?", "오인식", true),
            new ContextCorrect.Change(
                "[00:01] 상대: 어, 지금 가고 있어.",
                "[00:01] 상대: 어, 지금 가고 있어요.",
                "말끝",
                true));
    assertTrue(ContextPending.add(f, "call-1", "서방", changes, 1000L));
    assertTrue(
        ContextPending.add(
            f,
            "call-2",
            "엄마",
            Collections.singletonList(new ContextCorrect.Change("엄마", "어머니", "", true)),
            2000L));
    String raw =
        "요약: 통화\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 상대: 어, 지금 가고 있어.\n[00:07] 나: 따리 누를게?";
    assertFalse(ContextPending.prune(f, "call-1", raw));
    assertEquals(2, ContextPending.forCall(f, "call-1").size());

    String edited =
        "요약: 통화\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 상대: 어, 지금 가고 있어.\n[00:07] 나: 따 끊을게?";
    assertTrue(ContextPending.prune(f, "call-1", edited));
    List<ContextPending.Item> left = ContextPending.forCall(f, "call-1");
    assertEquals(1, left.size());
    assertEquals("[00:01] 상대: 어, 지금 가고 있어.", left.get(0).before);
    // 다른 통화의 제안은 그대로 둔다.
    assertEquals(1, ContextPending.forCall(f, "call-2").size());
    // 이미 정리된 뒤에는 다시 바뀌지 않는다.
    assertFalse(ContextPending.prune(f, "call-1", edited));
  }
}

package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class TranscriptHallucinationTest {
  static final String RAW =
      "요약: 예약 확인 통화\n"
          + Transcript.SEPARATOR_LINE
          + "\n"
          + "[00:01] 나: 여보세요\n"
          + "[00:04] 상대: 네 예약 확인할게요\n"
          + "[00:30] 상대: 가짜 줄\n"
          + "[02:10] 나: 또 가짜\n";

  @Test
  public void dropsLinesBeyondDurationPlusGrace() {
    // 실제 길이 5초 + 여유 2초 = 7초(00:07)까지는 남기고, 그 뒤 시각 줄은 지운다.
    String out = Transcript.dropHallucinated(RAW, 5000, 2000);
    assertTrue(out.contains("[00:01] 나: 여보세요"));
    assertTrue(out.contains("[00:04] 상대: 네 예약 확인할게요"));
    assertFalse(out.contains("가짜 줄"));
    assertFalse(out.contains("또 가짜"));
    // 요약 헤더와 구분선은 그대로 남는다.
    assertTrue(out.startsWith("요약: 예약 확인 통화\n" + Transcript.SEPARATOR_LINE + "\n"));
    assertEquals(2, new Transcript(out).lines.size());
  }

  @Test
  public void boundaryAtLimitIsKept() {
    String raw =
        "요약: 경계\n" + Transcript.SEPARATOR_LINE + "\n[00:07] 나: 딱 경계\n[00:08] 나: 넘음\n";
    String out = Transcript.dropHallucinated(raw, 5000, 2000);
    assertTrue(out.contains("[00:07] 나: 딱 경계"));
    assertFalse(out.contains("넘음"));
    assertEquals(1, new Transcript(out).lines.size());
  }

  @Test
  public void returnsEmptyWhenEveryLineIsHallucinated() {
    String raw =
        "요약: 이상한 꿈\n"
            + Transcript.SEPARATOR_LINE
            + "\n[01:00] 나: 안녕\n[02:00] 상대: 반가워요\n";
    assertEquals("", Transcript.dropHallucinated(raw, 2000, 2000));
  }

  @Test
  public void headerOnlyTranscriptIsNotUploaded() {
    // 대사 줄이 하나도 없거나 모두 지워진 전사문은 헤더(요약·구분선)만 남겨 돌려주지 않고 빈 결과로 본다.
    String headerOnly = "요약: 머리만\n" + Transcript.SEPARATOR_LINE + "\n";
    assertEquals("", Transcript.dropHallucinated(headerOnly, 5000, 2000));
    String headerWithLateLine =
        "요약: 머리만\n" + Transcript.SEPARATOR_LINE + "\n[01:00] 나: 가짜\n";
    assertEquals("", Transcript.dropHallucinated(headerWithLateLine, 2000, 2000));
  }

  @Test
  public void unknownDurationLeavesTranscriptUntouched() {
    assertEquals(RAW, Transcript.dropHallucinated(RAW, 0, 2000));
    assertEquals(RAW, Transcript.dropHallucinated(RAW, -1, 2000));
    assertEquals("", Transcript.dropHallucinated(null, 5000, 2000));
  }

  @Test
  public void linesWithoutStampAreKept() {
    String raw = "요약: 메모\n" + Transcript.SEPARATOR_LINE + "\n[00:03] 나: 안녕\n메모 줄\n";
    String out = Transcript.dropHallucinated(raw, 10000, 2000);
    assertTrue(out.contains("메모 줄"));
    assertEquals(2, new Transcript(out).lines.size());
  }
}

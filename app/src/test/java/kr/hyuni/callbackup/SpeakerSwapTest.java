package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class SpeakerSwapTest {
  static final String HEADER =
      "요약: 샘플식당 예약 확인 통화\r\n"
          + "파일: 통화 녹음 사장님_261221_213023.m4a.txt\r\n"
          + "길이: 155.3초\r\n"
          + "화자: 나\r\n"
          + "----------------------------------------\r\n";

  static final String BODY =
      "[00:01] 나: 여보세요\r\n"
          + "[00:05] 상대: 네, 예약 확인하려고요\r\n"
          + "[00:09] 상대방: 잠시만요\r\n"
          + "나: 시각 없는 대사\r\n"
          + "[00:12] 상대: 나: 인용한 말\r\n"
          + "[00:15] 미상: 다른 사람\r\n"
          + "\r\n"
          + "[00:20] 나: 고맙습니다\r\n";

  static final String FULL = HEADER + BODY;

  @Test
  public void headerPreservedExactly() {
    String swapped = Transcript.swapSpeakers(FULL);
    assertTrue(swapped.startsWith(HEADER));
    // The header's own 화자: field stays untouched.
    assertTrue(swapped.contains("화자: 나\r\n"));
    assertEquals(155300, new Transcript(swapped).lengthMs);
    assertEquals("샘플식당 예약 확인 통화", new Transcript(swapped).summary);
  }

  @Test
  public void onlySpeakerLabelsSwap() {
    String swapped = Transcript.swapSpeakers(FULL);
    String expectedBody =
        "[00:01] 상대: 여보세요\r\n"
            + "[00:05] 나: 네, 예약 확인하려고요\r\n"
            + "[00:09] 상대방: 잠시만요\r\n"
            + "상대: 시각 없는 대사\r\n"
            + "[00:12] 나: 나: 인용한 말\r\n"
            + "[00:15] 미상: 다른 사람\r\n"
            + "\r\n"
            + "[00:20] 상대: 고맙습니다\r\n";
    assertEquals(HEADER + expectedBody, swapped);

    // Timestamps, millisecond offsets and message bodies are identical before and after;
    // only 나/상대 labels change.
    Transcript a = new Transcript(FULL), b = new Transcript(swapped);
    assertEquals(a.lines.size(), b.lines.size());
    for (int i = 0; i < a.lines.size(); i++) {
      assertEquals(a.lines.get(i).stamp, b.lines.get(i).stamp);
      assertEquals(a.lines.get(i).ms, b.lines.get(i).ms);
      assertEquals(a.lines.get(i).body, b.lines.get(i).body);
      String who = a.lines.get(i).who;
      if ("나".equals(who)) assertEquals("상대", b.lines.get(i).who);
      else if ("상대".equals(who)) assertEquals("나", b.lines.get(i).who);
      else assertEquals(who, b.lines.get(i).who);
    }
  }

  @Test
  public void doubleSwapReturnsOriginal() {
    String once = Transcript.swapSpeakers(FULL);
    String twice = Transcript.swapSpeakers(once);
    assertEquals(FULL, twice);
  }

  @Test
  public void bomCrlfAndNoTrailingNewlinePreserved() {
    String raw =
        "\ufeff요약: 인사\n------------------------------\n[00:01] 나: 안녕\r\n[00:02] 상대: 네";
    String once = Transcript.swapSpeakers(raw);
    assertEquals(
        "\ufeff요약: 인사\n------------------------------\n[00:01] 상대: 안녕\r\n[00:02] 나: 네",
        once);
    assertEquals(raw, Transcript.swapSpeakers(once));
  }

  @Test
  public void transcriptWithoutHeaderSwapsAllLines() {
    String plain = "[00:01] 나: 안녕\n[00:03] 상대: 응\n계속";
    assertEquals(
        "[00:01] 상대: 안녕\n[00:03] 나: 응\n계속", Transcript.swapSpeakers(plain));

    String noSpeakers = "요약: 통화\n----------------------------------------\n[00:01] 미상: 음\n일반 줄글";
    assertEquals(noSpeakers, Transcript.swapSpeakers(noSpeakers));
    assertEquals("", Transcript.swapSpeakers(""));
    assertEquals("", Transcript.swapSpeakers(null));
  }

  @Test
  public void swapWhoOnlyMapsTwoLabels() {
    assertEquals("상대", Transcript.swapWho("나"));
    assertEquals("나", Transcript.swapWho("상대"));
    // Only the standard normalized labels are swapped so a double swap restores the exact text.
    assertNull(Transcript.swapWho("상대방"));
    assertNull(Transcript.swapWho("화자 1"));
    assertNull(Transcript.swapWho("미상"));
    assertNull(Transcript.swapWho(""));
  }

  @Test
  public void swappedTranscriptStaysFormatted() {
    String valid =
        "요약: 예약 확인\n"
            + "----------------------------------------\n"
            + "[00:01] 나: 여보세요\n"
            + "[00:05] 상대: 네";
    String swapped = Transcript.swapSpeakers(valid);
    assertTrue(Continuous.formatted(valid));
    assertTrue(Continuous.formatted(swapped));
    assertEquals(valid, Transcript.swapSpeakers(swapped));
  }

  @Test
  public void previewSummaryUnaffectedBySwap() {
    String swapped = Transcript.swapSpeakers(FULL);
    assertEquals(Transcript.preview(FULL, "x.txt"), Transcript.preview(swapped, "x.txt"));
  }

  @Test
  public void linesWithColonsInBodyAreSafe() {
    List<String> lines = new ArrayList<>();
    lines.add("주소: 서울 강남구");
    lines.add("[00:05] 나: 주소: 강남구");
    String raw = String.join("\n", lines);
    assertEquals("주소: 서울 강남구\n[00:05] 상대: 주소: 강남구", Transcript.swapSpeakers(raw));
  }
}

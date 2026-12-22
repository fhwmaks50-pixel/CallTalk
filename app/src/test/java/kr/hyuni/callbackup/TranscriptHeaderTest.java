package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class TranscriptHeaderTest {
  static final String HEADER =
      "요약: 샘플식당 예약 확인 통화\r\n"
          + "파일: 통화 녹음 사장님_261221_213023.m4a.txt\r\n"
          + "길이: 155.3초\r\n"
          + "----------------------------------------\r\n"
          + "[00:01] 나: 여보세요\r\n"
          + "[00:05] 상대: 네, 예약 확인하려고요\r\n";

  @Test
  public void headerHiddenFromBubbles() {
    Transcript t = new Transcript(HEADER);
    assertEquals(2, t.lines.size());
    assertEquals("여보세요", t.lines.get(0).body);
    assertEquals("상대", t.lines.get(1).who);
    assertTrue(t.lines.get(0).me());
  }

  @Test
  public void headerFields() {
    Transcript t = new Transcript(HEADER);
    assertEquals("샘플식당 예약 확인 통화", t.summary);
    assertEquals("통화 녹음 사장님_261221_213023.m4a.txt", t.file);
    assertEquals(155300, t.lengthMs);
  }

  @Test
  public void previewPrefersSummary() {
    assertEquals("샘플식당 예약 확인 통화", Transcript.preview(HEADER, "x.txt"));
  }

  @Test
  public void previewFallsBackToFirstDialogueWithoutSpeaker() {
    String raw =
        "파일: a.m4a\n길이: 45초\n----------\n[00:02] 나: 어디세요?\n[00:04] 상대: 집이요";
    assertEquals("어디세요?", Transcript.preview(raw, "a.txt"));
  }

  @Test
  public void previewFallsBackToFileNameWhenNoDialogue() {
    String raw = "요약 없음\n파일: 통화.m4a\n길이: 2분 35초\n" + "─".repeat(10) + "\n";
    assertEquals("통화.m4a", Transcript.preview(raw, "통화.m4a.txt"));
    assertEquals("이름.txt", Transcript.preview("", "이름.txt"));
    assertEquals("이름.txt", Transcript.preview("   \n", "이름.txt"));
  }

  @Test
  public void separatorVariants() {
    for (String sep :
        new String[] {"----------", "─".repeat(10), "  --------------------------------  "}) {
      Transcript t = new Transcript("요약: 인사\n" + sep + "\n[00:01] 나: 안녕");
      assertEquals(1, t.lines.size());
      assertEquals("안녕", t.lines.get(0).body);
      assertEquals("인사", t.summary);
    }
    // Short dash runs are dialogue, and files without a separator keep every line.
    Transcript plain = new Transcript("[00:01] 나: 안녕\n---------\n계속");
    assertEquals(3, plain.lines.size());
    assertEquals(-1, plain.lengthMs);
    assertEquals("", plain.summary);
  }

  @Test
  public void editKeepsHeaderBlock() {
    Transcript t = new Transcript(HEADER);
    BubbleEdit e = new BubbleEdit(t, 1);
    e.text = "네, 예약 확인 전화드렸어요";
    String next = e.next();
    assertTrue(next.startsWith(HEADER.substring(0, HEADER.indexOf("[00:05]"))));
    Transcript saved = new Transcript(next);
    assertEquals(2, saved.lines.size());
    assertEquals("네, 예약 확인 전화드렸어요", saved.lines.get(1).body);
    assertEquals("샘플식당 예약 확인 통화", saved.summary);
    assertEquals(155300, saved.lengthMs);
  }

  @Test
  public void speakerSwapKeepsHeader() {
    Transcript t = new Transcript(HEADER);
    BubbleEdit e = new BubbleEdit(t, 0);
    e.swapped = true;
    String next = e.next();
    assertTrue(next.startsWith(HEADER.substring(0, HEADER.indexOf("[00:01]"))));
    assertEquals("상대", new Transcript(next).lines.get(0).who);
  }

  @Test
  public void lengthFormats() {
    assertEquals(155300, Transcript.parseLength("155.3초"));
    assertEquals(155000, Transcript.parseLength("2분 35초"));
    assertEquals(155000, Transcript.parseLength("02:35"));
    assertEquals(3725000, Transcript.parseLength("1:02:05"));
    assertEquals(45000, Transcript.parseLength("45초"));
    assertEquals(-1, Transcript.parseLength(""));
    assertEquals(-1, Transcript.parseLength("알 수 없음"));
    assertEquals("2분 35초", Transcript.formatLength(155300));
    assertEquals("45초", Transcript.formatLength(45000));
    assertEquals("2분", Transcript.formatLength(120000));
    assertEquals("1시간 2분 5초", Transcript.formatLength(3725000));
    assertEquals("", Transcript.formatLength(-1));
    assertEquals("2026.02.28 22:20 · 2분 35초", Transcript.badge("2026.02.28 22:20", 155300));
    assertEquals("2026.02.28 22:20", Transcript.badge("2026.02.28 22:20", -1));
  }

  @Test
  public void geminiNormalizeAddsHeaderAndCleansFences() {
    String raw =
        "```\n**요약:** 사장님과 예약 시간 확인\n"
            + Transcript.SEPARATOR_LINE
            + "\n[0:05] 나: 여보세요\n[00:09] 상대방: 네\n[1:02] 나(사용자): 고맙습니다\n```";
    String out = Gemini.normalize(raw);
    assertTrue(
        out.startsWith("요약: 사장님과 예약 시간 확인\n" + Transcript.SEPARATOR_LINE + "\n"));
    assertTrue(out.contains("[00:05] 나: 여보세요"));
    assertTrue(out.contains("[00:09] 상대: 네"));
    assertTrue(out.contains("[01:02] 나: 고맙습니다"));
    assertTrue(Continuous.formatted(out));
  }

  @Test
  public void geminiNormalizeFallsBackToDialogueSummary() {
    String out = Gemini.normalize("안녕하세요, 오늘 저녁 예약 가능할까요?\n[00:03] 상대: 네 가능합니다");
    assertTrue(out.startsWith("요약: "));
    assertTrue(Continuous.formatted(out));
    assertTrue(out.contains(Transcript.SEPARATOR_LINE));
    Transcript t = new Transcript(out);
    assertEquals(1, t.lines.size());
    assertTrue(t.summary.length() > 0 && t.summary.length() <= 31);
  }

  @Test
  public void geminiNormalizeRejectsNonDialogue() {
    assertFalse(Continuous.formatted(Gemini.normalize("전사가 실패했습니다")));
    assertFalse(
        Continuous.formatted(Gemini.normalize("요약: 인사\n" + Transcript.SEPARATOR_LINE)));
  }

  @Test
  public void formattedAcceptsHeaderTranscript() {
    assertTrue(Continuous.formatted(HEADER));
    assertEquals("샘플식당 예약 확인 통화", Transcript.preview(HEADER, "x"));
  }
}

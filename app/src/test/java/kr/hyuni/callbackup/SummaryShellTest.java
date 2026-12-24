package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class SummaryShellTest {
  @Test
  public void promptsForbidShellSummaryAndAskForRealCore() {
    for (String section : new String[] {"transcribe", "summary"}) {
      String prompt = PromptConfig.defaults().prompt(section);
      assertTrue(section, prompt.contains("껍데기"));
      assertTrue(section, prompt.contains("통화 녹음 파일입니다"));
      assertTrue(section, prompt.contains("실제 대화"));
    }
    String backfill = SummaryBackfillPolicy.systemPrompt(PromptConfig.defaults());
    assertTrue(backfill.contains("껍데기"));
    assertTrue(backfill.contains("실제 대화"));
  }

  @Test
  public void detectsCommonShellSummaries() {
    assertTrue(SummaryBackfillPolicy.isShellSummary("민수와의 통화 녹음 파일입니다."));
    assertTrue(SummaryBackfillPolicy.isShellSummary("민수와의 통화 녹음 파일입니다"));
    assertTrue(SummaryBackfillPolicy.isShellSummary("통화 녹음 요약입니다."));
    assertTrue(SummaryBackfillPolicy.isShellSummary("통화 내용을 요약한 것입니다."));
    assertTrue(SummaryBackfillPolicy.isShellSummary("통화 요약입니다"));
    assertTrue(SummaryBackfillPolicy.isShellSummary("통화 기록입니다"));
    // 실제 대화 내용을 담은 요약은 껍데기로 보지 않는다.
    assertFalse(SummaryBackfillPolicy.isShellSummary("데리러 가지 못해 미안하다는 말에 지금 갈지 물음"));
    assertFalse(SummaryBackfillPolicy.isShellSummary("오늘 통화 요약"));
    assertFalse(SummaryBackfillPolicy.isShellSummary("엄마와 저녁 약속"));
    assertFalse(SummaryBackfillPolicy.isShellSummary(""));
    assertFalse(SummaryBackfillPolicy.isShellSummary(null));
  }

  @Test
  public void parseReplyRejectsShellSummary() {
    assertEquals("", SummaryBackfillPolicy.parseReply("민수와의 통화 녹음 파일입니다."));
    assertEquals("", SummaryBackfillPolicy.parseReply("요약: 통화 녹음 요약입니다."));
    // 실제 내용 요약은 그대로 통과한다.
    assertEquals(
        "데리러 못 가 미안하다며 지금 갈지 물었어요",
        SummaryBackfillPolicy.parseReply("데리러 못 가 미안하다며 지금 갈지 물었어요"));
  }

  @Test
  public void geminiNormalizeReplacesShellWithFirstDialogue() {
    String raw =
        "요약: 민수와의 통화 녹음 파일입니다.\n"
            + "[00:01] 나: 지금 데리러 갈까?\n"
            + "[00:05] 상대: 미안해, 데리러 가야 되는데.\n";
    String out = Gemini.normalize(raw);
    assertFalse(out.contains("통화 녹음 파일입니다"));
    assertTrue(out.startsWith("요약: 지금 데리러 갈까"));
    assertTrue(Continuous.formatted(out));
  }
}

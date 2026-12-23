package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class BriefingTest {
  @Test
  public void parsesJsonReplyInsideCodeFence() {
    String reply =
        "```json\n"
            + "{\"summary\":\"금요일 저녁 단체 예약 6팀 확정\","
            + "\"briefing\":[\"**예약**: 금요일 저녁 예약 총 6팀 확정\",\"롤 5시 / 7시 세팅 완료\"],"
            + "\"mindmap\":{\"root\":\"금요일 예약 6팀\",\"branches\":[\"홀 2개 비우기\",\"롤 5시 / 7시\",\"주방 배치\"]}}\n"
            + "```";
    Briefing.Data d = Briefing.parse(reply);
    assertNotNull(d);
    assertEquals("금요일 저녁 단체 예약 6팀 확정", d.summary);
    assertEquals(2, d.briefing.size());
    assertEquals("예약: 금요일 저녁 예약 총 6팀 확정", d.briefing.get(0));
    assertEquals("금요일 예약 6팀", d.root);
    assertEquals(3, d.branches.size());
    assertEquals("홀 2개 비우기", d.branches.get(0));
  }

  @Test
  public void parsesPlainLineReplyAsFallback() {
    String reply =
        "한 줄 요약: 갈비 예약 확인 통화\n"
            + "브리핑:\n"
            + "- 오후 6시 예약 확인\n"
            + "- 4명 테이블 배정\n"
            + "마인드맵: 예약 확인\n"
            + "- 오후 6시\n"
            + "- 테이블 4명\n";
    Briefing.Data d = Briefing.parse(reply);
    assertNotNull(d);
    assertEquals("갈비 예약 확인 통화", d.summary);
    assertEquals(2, d.briefing.size());
    assertEquals("오후 6시 예약 확인", d.briefing.get(0));
    assertEquals("예약 확인", d.root);
    assertEquals(2, d.branches.size());
    assertEquals("오후 6시", d.branches.get(0));
  }

  @Test
  public void rejectsUnusableReply() {
    assertNull(Briefing.parse(null));
    assertNull(Briefing.parse(""));
    assertNull(Briefing.parse("설명만 있고 브리핑이 없어요"));
  }

  @Test
  public void jsonRoundTripAndStaleFingerprint() {
    Briefing.Data d = new Briefing.Data();
    d.summary = "요약";
    d.briefing.add("하나");
    d.root = "중심";
    d.branches.add("가지");
    d.fp = Briefing.fingerprint("요약: a\n----\n[00:00] 나: 안녕");
    Briefing.Data back = Briefing.Data.fromJson(d.toJson());
    assertEquals("요약", back.summary);
    assertEquals(1, back.briefing.size());
    assertEquals("중심", back.root);
    assertEquals(1, back.branches.size());
    assertFalse(Briefing.stale(back, "요약: a\n----\n[00:00] 나: 안녕"));
    assertTrue(Briefing.stale(back, "요약: b\n----\n[00:00] 나: 안녕"));
    // 지문이 비어 있는 예전 자료는 오래됐다고 하지 않는다.
    back.fp = "";
    assertFalse(Briefing.stale(back, "다른 글"));
  }

  @Test
  public void promptAsksForJsonAndKeepsExtraInstruction() {
    PromptConfig cfg =
        new PromptConfig(1, 30, "", "", "추가 요약 지침", "", "");
    String p = Briefing.systemPrompt(cfg);
    assertTrue(p.contains("\"summary\""));
    assertTrue(p.contains("\"briefing\""));
    assertTrue(p.contains("\"mindmap\""));
    assertTrue(p.contains("추가 요약 지침"));
    String plain = Briefing.systemPrompt(null);
    assertFalse(plain.contains("[요약 추가 지침]"));
  }

  @Test
  public void cleanStripsMarkdownAndCapsLength() {
    assertEquals("짧은 문장", Briefing.clean("- **짧은 문장**", 40));
    String longText = Briefing.clean(String.join("", java.util.Collections.nCopies(30, "가")), 10);
    assertEquals(10, longText.length());
    assertTrue(longText.endsWith("…"));
  }
}

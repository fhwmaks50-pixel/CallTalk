package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.Arrays;
import org.junit.Test;

public class BriefingTemplateTest {
  @Test
  public void templateNamesAndNormalize() {
    assertEquals("default", Briefing.normalizeTemplate(null));
    assertEquals("default", Briefing.normalizeTemplate("기본"));
    assertEquals("meeting", Briefing.normalizeTemplate("meeting"));
    assertEquals("interview", Briefing.normalizeTemplate("interview"));
    assertEquals("회의록", Briefing.templateLabel("meeting"));
    assertEquals("인터뷰", Briefing.templateLabel("interview"));
    assertEquals("기본", Briefing.templateLabel("default"));
  }

  @Test
  public void meetingPromptAsksForStructuredJson() {
    String p = Briefing.systemPrompt(null, "meeting");
    assertTrue(p.contains("\"attendees\""));
    assertTrue(p.contains("\"agenda\""));
    assertTrue(p.contains("\"decisions\""));
    assertTrue(p.contains("\"todos\""));
    // 기본 지침도 그대로 유지된다.
    String base = Briefing.systemPrompt(null, "default");
    assertTrue(base.contains("\"briefing\""));
    assertTrue(base.contains("\"mindmap\""));
  }

  @Test
  public void interviewPromptAsksForQaList() {
    String p = Briefing.systemPrompt(null, "interview");
    assertTrue(p.contains("\"qa\""));
    assertTrue(p.contains("\"q\""));
    assertTrue(p.contains("\"a\""));
  }

  @Test
  public void parsesMeetingJsonInsideCodeFence() {
    String reply =
        "```json\n"
            + "{\"summary\":\"금요일 회의\","
            + "\"attendees\":[\"민수\",\"박 사장님\"],"
            + "\"agenda\":[\"예약 현황\",\"재고\"],"
            + "\"decisions\":[\"금요일 6시 팀 미팅\"],"
            + "\"todos\":[\"민수 · 롤 5시 세팅\"]}\n"
            + "```";
    Briefing.Data d = Briefing.parse(reply, "meeting");
    assertNotNull(d);
    assertTrue(d.hasTemplate("meeting"));
    assertFalse(d.hasTemplate("interview"));
    assertEquals("금요일 회의", d.summary);
    assertEquals(Arrays.asList("민수", "박 사장님"), d.attendees);
    assertEquals(2, d.agenda.size());
    assertEquals("금요일 6시 팀 미팅", d.decisions.get(0));
    assertEquals("민수 · 롤 5시 세팅", d.todos.get(0));
  }

  @Test
  public void parsesInterviewJsonWithQa() {
    String reply =
        "{\"summary\":\"신입 면접\",\"qa\":[{\"q\":\"자기소개 해 주세요\",\"a\":\"동네에서 3년 일했어요\"},"
            + "{\"q\":\"주말 가능?\",\"a\":\"가능해요\"}]}";
    Briefing.Data d = Briefing.parse(reply, "interview");
    assertNotNull(d);
    assertTrue(d.hasTemplate("interview"));
    assertEquals(2, d.qa.size());
    assertEquals("자기소개 해 주세요", d.qa.get(0).q);
    assertEquals("동네에서 3년 일했어요", d.qa.get(0).a);
    assertEquals("주말 가능?", d.qa.get(1).q);
  }

  @Test
  public void templateParseRejectsUnusableReplySafely() {
    assertNull(Briefing.parse(null, "meeting"));
    assertNull(Briefing.parse("", "interview"));
    // JSON이 아니거나 필수 필드가 없으면 null로 안전 처리한다.
    assertNull(Briefing.parse("설명만 있음", "meeting"));
    assertNull(Briefing.parse("{\"summary\":\"요약만\"}", "meeting"));
    assertNull(Briefing.parse("{\"summary\":\"요약만\"}", "interview"));
    // 기본 템플릿은 기존 파서 그대로 동작한다.
    Briefing.Data d = Briefing.parse("{\"summary\":\"요약\",\"briefing\":[\"하나\"]}", "default");
    assertNotNull(d);
    assertEquals("요약", d.summary);
  }

  @Test
  public void templateFieldsRoundTripJson() {
    Briefing.Data d = new Briefing.Data();
    d.summary = "요약";
    d.attendees.add("민수");
    d.agenda.add("안건1");
    d.decisions.add("결정1");
    d.todos.add("할일1");
    d.qa.add(new Briefing.Qa("질문1", "답변1"));
    Briefing.Data back = Briefing.Data.fromJson(d.toJson());
    assertEquals(Arrays.asList("민수"), back.attendees);
    assertEquals(Arrays.asList("안건1"), back.agenda);
    assertEquals(Arrays.asList("결정1"), back.decisions);
    assertEquals(Arrays.asList("할일1"), back.todos);
    assertEquals(1, back.qa.size());
    assertEquals("질문1", back.qa.get(0).q);
    assertEquals("답변1", back.qa.get(0).a);
    assertTrue(back.hasTemplate("meeting"));
    assertTrue(back.hasTemplate("interview"));
    assertFalse(back.empty());
  }

  @Test
  public void oldJsonWithoutTemplateFieldsStillLoads() {
    // 기존 캐시(필드 없음)와 호환: 템플릿 필드는 빈 값.
    String old =
        "{\"summary\":\"예전 요약\",\"briefing\":[\"하나\"],"
            + "\"mindmap\":{\"root\":\"주제\",\"branches\":[\"가지\"]},\"fp\":\"abc\",\"at\":1}";
    Briefing.Data d;
    try {
      d = Briefing.Data.fromJson(new org.json.JSONObject(old));
    } catch (Exception e) {
      throw new AssertionError(e);
    }
    assertEquals("예전 요약", d.summary);
    assertTrue(d.attendees.isEmpty());
    assertTrue(d.qa.isEmpty());
    assertFalse(d.hasTemplate("meeting"));
    assertFalse(d.hasTemplate("interview"));
    assertTrue(d.hasTemplate("default"));
    assertFalse(d.empty());
  }

  @Test
  public void fillMissingFromKeepsDefaultCacheWhenMeetingIsSaved() {
    // 기본 브리핑이 저장된 상태에서 회의록만 새로 만든 결과를 병합해도 기본 캐시가 살아남는다.
    Briefing.Data existing = new Briefing.Data();
    existing.summary = "기본 요약";
    existing.briefing.add("기본 항목");
    existing.root = "중심";
    existing.branches.add("가지");
    existing.fp = "fp1";

    Briefing.Data meeting = new Briefing.Data();
    meeting.attendees.add("민수");
    meeting.agenda.add("안건");
    meeting.decisions.add("결정");
    meeting.todos.add("할 일");
    meeting.fp = "fp1";
    meeting.fillMissingFrom(existing);

    assertEquals("기본 요약", meeting.summary);
    assertTrue(meeting.briefing.contains("기본 항목"));
    assertEquals("중심", meeting.root);
    assertTrue(meeting.branches.contains("가지"));
    assertTrue(meeting.attendees.contains("민수"));

    // 반대 방향: 회의록이 있는 상태에서 기본 브리핑 결과가 비어 있는 회의록 칸을 지우지 않는다.
    Briefing.Data base = new Briefing.Data();
    base.summary = "새 요약";
    base.briefing.add("새 항목");
    base.fp = "fp2";
    base.fillMissingFrom(meeting);
    assertEquals("새 요약", base.summary);
    assertTrue(base.attendees.contains("민수"));
    assertEquals("fp2", base.fp);
  }
}

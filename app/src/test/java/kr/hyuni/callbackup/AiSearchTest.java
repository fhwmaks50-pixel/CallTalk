package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class AiSearchTest {
  static List<AiSearch.Candidate> sample() {
    return Arrays.asList(
        new AiSearch.Candidate("c1", "id-1", "민수❤️", "26.12.21  21:30", "예약 확인", "[01:05] 상대: 예약 확인이요"),
        new AiSearch.Candidate("c2", "id-2", "김대표님", "26.12.20  18:00", "근무표", "[00:02] 나: 안녕하세요"));
  }

  @Test
  public void parseReplyReadsFencedJsonAndKeepsKnownCandidates() {
    String reply =
        "```json\n["
            + "{\"id\":\"c1\",\"time\":\"[01:05]\",\"reason\":\"예약 시간을 확인했어요\"},"
            + "{\"id\":\"c9\",\"time\":\"00:05\",\"reason\":\"없는 후보\"},"
            + "{\"id\":\"c1\",\"time\":\"00:00\",\"reason\":\"중복\"},"
            + "{\"id\":\"c2\",\"time\":\"\",\"reason\":\"근무표 이야기\"}"
            + "]\n```";
    List<AiSearch.Picked> picked = AiSearch.parseReply(reply, sample());
    assertEquals(2, picked.size());
    assertEquals("c1", picked.get(0).ref);
    assertEquals(65000, picked.get(0).ms);
    assertEquals("예약 시간을 확인했어요", picked.get(0).reason);
    assertEquals("c2", picked.get(1).ref);
    assertEquals(-1, picked.get(1).ms);
  }

  @Test
  public void parseReplyHandlesEmptyOrBrokenReplies() {
    assertTrue(AiSearch.parseReply(null, sample()).isEmpty());
    assertTrue(AiSearch.parseReply("관련 통화가 없어요", sample()).isEmpty());
    assertTrue(AiSearch.parseReply("[]", sample()).isEmpty());
    assertTrue(AiSearch.parseReply("[{\"id\":\"c1\"}", sample()).isEmpty());
    assertEquals(
        0, AiSearch.parseReply("[{\"id\":\"zz\",\"time\":\"00:01\"}]", sample()).size());
  }

  @Test
  public void parseTimeFormats() {
    assertEquals(-1, AiSearch.parseTime(""));
    assertEquals(-1, AiSearch.parseTime(null));
    assertEquals(-1, AiSearch.parseTime("알 수 없음"));
    assertEquals(65000, AiSearch.parseTime("01:05"));
    assertEquals(65000, AiSearch.parseTime("[1:05]"));
    assertEquals(3725000, AiSearch.parseTime("1:02:05"));
  }

  @Test
  public void candidatesSerializeCompactFields() {
    String json = AiSearch.toJson(sample()).toString();
    assertTrue(json.contains("\"id\":\"c1\""));
    assertTrue(json.contains("\"title\":\"민수❤️\""));
    assertTrue(json.contains("\"snippet\":\"[01:05] 상대: 예약 확인이요\""));
    assertEquals("[]", AiSearch.toJson(null).toString());
  }

  @Test
  public void searchRequestKeyMatchesQueryBoxEvenWithPartnerFilter() {
    String key = AiSearch.queryKey("예약", "");
    assertEquals("예약\n@", key);
    assertEquals("예약\n@사장님", AiSearch.queryKey("예약", "사장님"));
    // 예전 버그: 내부 식별자("예약\n@")를 검색창 문자열("예약")과 비교해 늘 달랐다.
    assertTrue(AiSearch.sameQuery("예약", "예약", ""));
    assertFalse(AiSearch.sameQuery("예약\n@", "예약", ""));
    assertTrue(AiSearch.sameQuery("@사장님 예약", "예약", "사장님"));
    assertFalse(AiSearch.sameQuery("@다른사람 예약", "예약", "사장님"));
    assertFalse(AiSearch.sameQuery("예약", "예약", "사장님"));
    assertFalse(AiSearch.sameQuery("다른검색", "예약", ""));
    assertFalse(AiSearch.sameQuery(null, "예약", ""));
  }

}

package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class AliasRecommendationsTest {
  private static String entry(String suggestionsJson, String status) {
    return "{"
        + "\"display\":\"010-1111-2222\",\"type\":\"mobile\",\"call_count\":1,"
        + "\"sample_file\":\"통화 녹음 01011112222_220105_100236.m4a\","
        + "\"suggestions\":"
        + suggestionsJson
        + (status == null ? "" : ",\"status\":\"" + status + "\"")
        + "}";
  }

  @Test
  public void parsesDriveRecommendationsWithNormalizedPhoneKeys() {
    String json =
        "{"
            + "\"01011112222\":"
            + entry("[\"신용 상담사\",\"금리 상담\",\"대출 상담\"]", "recommended")
            + ",\"+82 10-2222-3333\":"
            + entry("[\"상점 대표\",\"물건 분실 관련\",\"물건 관련 상담\"]", "recommended")
            + ",\"1588-1234\":"
            + entry("[\"한빛 고객센터\",\"우편 상담센터\",\"우체국 고객센터\"]", "recommended")
            + "}";
    Map<String, List<String>> recs = AliasRecommendations.parse(json);
    assertEquals(3, recs.size());
    assertEquals(
        Arrays.asList("신용 상담사", "금리 상담", "대출 상담"),
        recs.get("tel:01011112222"));
    // 표기가 달라도 aliasKey와 같은 tel:<숫자> 키로 모인다.
    assertEquals(
        Arrays.asList("상점 대표", "물건 분실 관련", "물건 관련 상담"),
        recs.get("tel:01022223333"));
    assertEquals(
        Arrays.asList("한빛 고객센터", "우편 상담센터", "우체국 고객센터"),
        recs.get("tel:15881234"));
    assertTrue(recs.containsKey(ContactAliases.aliasKey("010-1111-2222")));
  }

  @Test
  public void skipsEmptyUnknownAndNonPhoneEntries() {
    String json =
        "{"
            + "\"0211112222\":" // 추천 없음
            + entry("[]", "silent")
            + ",\"0801112222\":"
            + entry("[\"대출 권유\"]", "unknown") // status가 unknown이면 비어 있지 않아도 버린다
            + ",\"01033334444\":"
            + entry("[\"기관 상담\"]", "recommended")
            + ",\"01044445555\":\"not-an-object\""
            + ",\"김민수\":"
            + entry("[\"친구\"]", "recommended") // 전화번호 키가 아님
            + ",\"07011112222\":"
            + entry("[\"  \" , \"\", \" \"]", "recommended") // 정리 뒤 비는 추천
            + "}";
    Map<String, List<String>> recs = AliasRecommendations.parse(json);
    assertEquals(Collections.singleton("tel:01033334444"), recs.keySet());
    assertEquals(Collections.singletonList("기관 상담"), recs.get("tel:01033334444"));
  }

  @Test
  public void capsAtThreeSuggestionsAndCleansEachItem() {
    String json =
        "{"
            + "\"01011112222\":"
            + entry("[\"  1. 신용 상담사  \",\"신용 상담사\",\"금리 상담\",\"대출 상담\",\"네 번째\"]", "recommended")
            + ",\"01022223333\":"
            + entry("[\"아주아주아주아주아주아주아주아주아주 긴 이름\", 42, null]", "recommended")
            + "}";
    Map<String, List<String>> recs = AliasRecommendations.parse(json);
    assertEquals(
        Arrays.asList("신용 상담사", "금리 상담", "대출 상담"),
        recs.get("tel:01011112222"));
    List<String> one = recs.get("tel:01022223333");
    assertEquals(1, one.size());
    assertTrue(one.get(0).length() <= ContactAliases.MAX_LEN);
    assertTrue(one.get(0).endsWith("…"));
  }

  @Test
  public void malformedJsonFallsBackToEmptyMapWithoutThrowing() {
    assertTrue(AliasRecommendations.parse(null).isEmpty());
    assertTrue(AliasRecommendations.parse("").isEmpty());
    assertTrue(AliasRecommendations.parse("   \n ").isEmpty());
    assertTrue(AliasRecommendations.parse("{not json").isEmpty());
    assertTrue(AliasRecommendations.parse("[1,2,3]").isEmpty());
    assertTrue(AliasRecommendations.parse("null").isEmpty());
    assertTrue(AliasRecommendations.parse("{\"01011112222\":{\"suggestions\":").isEmpty());
    // BOM이 붙은 정상 JSON은 읽는다.
    Map<String, List<String>> recs =
        AliasRecommendations.parse("\ufeff{\"01011112222\":" + entry("[\"금리 상담\"]", "recommended") + "}");
    assertEquals(Collections.singletonList("금리 상담"), recs.get("tel:01011112222"));
  }

  @Test
  public void topReturnsFirstUsableSuggestion() {
    assertEquals("금리 상담", AliasRecommendations.top(Arrays.asList("금리 상담", "대출 상담")));
    assertEquals("대출 상담", AliasRecommendations.top(Arrays.asList("  ", "", "대출 상담")));
    assertEquals("", AliasRecommendations.top(Collections.emptyList()));
    assertEquals("", AliasRecommendations.top(null));
  }

  @Test
  public void userAliasWinsOverAiSuggestionWithoutBadge() {
    AliasRecommendations.Resolved r =
        AliasRecommendations.resolve(
            "010-1111-2222",
            "대출 상담사",
            "신용 상담사",
            Arrays.asList("신용 상담사", "금리 상담"),
            false);
    assertEquals("대출 상담사", r.name);
    assertFalse(r.ai);
  }

  @Test
  public void aiNameShowsOnlyForUncontactedNumbersWithoutUserAlias() {
    List<String> sugg = Arrays.asList("신용 상담사", "금리 상담", "대출 상담");
    AliasRecommendations.Resolved ai =
        AliasRecommendations.resolve("010-1111-2222", "", "신용 상담사", sugg, false);
    assertEquals("신용 상담사", ai.name);
    assertTrue(ai.ai);

    // ai_auto가 비어 있으면 추천 목록 1번을 쓴다.
    AliasRecommendations.Resolved fromList =
        AliasRecommendations.resolve("01011112222", null, "", sugg, false);
    assertEquals("신용 상담사", fromList.name);
    assertTrue(fromList.ai);

    // 연락처에 저장된 번호면 AI 이름을 쓰지 않고 원래 번호를 보여 준다.
    AliasRecommendations.Resolved contact =
        AliasRecommendations.resolve("010-1111-2222", "", "신용 상담사", sugg, true);
    assertEquals("010-1111-2222", contact.name);
    assertFalse(contact.ai);

    // 추천이 없으면 번호 그대로.
    AliasRecommendations.Resolved none =
        AliasRecommendations.resolve("010-1111-2222", "", "", Collections.emptyList(), false);
    assertEquals("010-1111-2222", none.name);
    assertFalse(none.ai);

    // 전화번호가 아닌 제목에는 AI 이름을 붙이지 않는다.
    AliasRecommendations.Resolved named =
        AliasRecommendations.resolve("김민수", "", "아무개", sugg, false);
    assertEquals("김민수", named.name);
    assertFalse(named.ai);
  }

  @Test
  public void clearingUserAliasRevertsToAiNameThenRawNumber() {
    List<String> sugg = Arrays.asList("신용 상담사", "금리 상담");
    // 1) 사용자 별칭이 있을 때: 배지 없음
    AliasRecommendations.Resolved saved =
        AliasRecommendations.resolve("01011112222", "내 별칭", "신용 상담사", sugg, false);
    assertEquals("내 별칭", saved.name);
    assertFalse(saved.ai);

    // 2) 별칭을 지우면 AI 추천이 남아 있으니 AI 이름 + 배지로 돌아간다.
    AliasRecommendations.Resolved cleared =
        AliasRecommendations.resolve("01011112222", "", "신용 상담사", sugg, false);
    assertEquals("신용 상담사", cleared.name);
    assertTrue(cleared.ai);

    // 3) 추천까지 없으면 원래 번호로 돌아간다.
    AliasRecommendations.Resolved bare =
        AliasRecommendations.resolve("01011112222", "", "", Collections.emptyList(), false);
    assertEquals("01011112222", bare.name);
    assertFalse(bare.ai);
  }

  @Test
  public void dueForCheckRunsOncePerDayAndNeedsApplyTracksModifiedTime() {
    long now = 1_800_000_000_000L;
    long day = AliasRecommendations.CHECK_INTERVAL_MS;
    assertTrue(AliasRecommendations.dueForCheck(now, 0L));
    assertFalse(AliasRecommendations.dueForCheck(now, now - 1000L));
    assertFalse(AliasRecommendations.dueForCheck(now, now - day + 1L));
    assertTrue(AliasRecommendations.dueForCheck(now, now - day));
    assertTrue(AliasRecommendations.dueForCheck(now, now - 2 * day));
    assertTrue(AliasRecommendations.dueForCheck(now, now + 5000L)); // 시계가 뒤로 가도 다시 확인

    String t1 = "2026-12-22T06:53:30.892Z";
    String t2 = "2026-12-22T07:10:00.000Z";
    assertTrue(AliasRecommendations.needsApply(t1, ""));
    assertTrue(AliasRecommendations.needsApply(t1, null));
    assertFalse(AliasRecommendations.needsApply(t1, t1));
    assertTrue(AliasRecommendations.needsApply(t2, t1));
    assertTrue(AliasRecommendations.needsApply(t1, "다른값"));
  }
}

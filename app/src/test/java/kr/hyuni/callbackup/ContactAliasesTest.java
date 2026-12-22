package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class ContactAliasesTest {
  @Test
  public void detectsPhoneOnlyCallerTitles() {
    assertTrue(ContactAliases.isPhoneOnly("01012345678"));
    assertTrue(ContactAliases.isPhoneOnly("010-1234-5678"));
    assertTrue(ContactAliases.isPhoneOnly("010 1234 5678"));
    assertTrue(ContactAliases.isPhoneOnly("0800000000"));
    assertTrue(ContactAliases.isPhoneOnly("080-000-0000"));
    assertTrue(ContactAliases.isPhoneOnly("1588-1234"));
    assertTrue(ContactAliases.isPhoneOnly("+82 10-1234-5678"));
    assertTrue(ContactAliases.isPhoneOnly("02-123-4567"));
    assertTrue(ContactAliases.isPhoneOnly("0504-0000-0001"));
    assertTrue(ContactAliases.isPhoneOnly("050400000002"));
    assertTrue(ContactAliases.isPhoneOnly("0503 0000 0003"));

    assertFalse(ContactAliases.isPhoneOnly("0504-0000-00010"));
    assertFalse(ContactAliases.isPhoneOnly("44009095"));
    assertFalse(ContactAliases.isPhoneOnly("050-1234"));

    assertFalse(ContactAliases.isPhoneOnly("김민수"));
    assertFalse(ContactAliases.isPhoneOnly("SKT 고객센터"));
    assertFalse(ContactAliases.isPhoneOnly("알 수 없는 상대"));
    assertFalse(ContactAliases.isPhoneOnly("010-1234-5678 김민수"));
    assertFalse(ContactAliases.isPhoneOnly("2026-12-22"));
    assertFalse(ContactAliases.isPhoneOnly("1234"));
    assertFalse(ContactAliases.isPhoneOnly(""));
    assertFalse(ContactAliases.isPhoneOnly("   "));
    assertFalse(ContactAliases.isPhoneOnly(null));
  }

  @Test
  public void normalizesPhoneVariantsIntoOneAliasKey() {
    assertEquals("01012345678", ContactAliases.normalizePhoneKey("010-1234-5678"));
    assertEquals("01012345678", ContactAliases.normalizePhoneKey("010 1234 5678"));
    assertEquals("01012345678", ContactAliases.normalizePhoneKey("01012345678"));
    assertEquals("01012345678", ContactAliases.normalizePhoneKey("+82 10-1234-5678"));
    assertEquals("01012345678", ContactAliases.normalizePhoneKey("+82 010-1234-5678"));
    assertEquals("0800000000", ContactAliases.normalizePhoneKey("080-000-0000"));
    assertEquals("15881234", ContactAliases.normalizePhoneKey("1588-1234"));
    assertEquals("", ContactAliases.normalizePhoneKey(""));
    assertEquals("", ContactAliases.normalizePhoneKey(null));

    // 하이픈·공백·국가번호 표기가 달라도 같은 별칭 키를 쓴다.
    String key = ContactAliases.aliasKey("010-1234-5678");
    assertEquals("tel:01012345678", key);
    assertEquals(key, ContactAliases.aliasKey("01012345678"));
    assertEquals(key, ContactAliases.aliasKey("010 1234 5678"));
    assertEquals(key, ContactAliases.aliasKey("+82 10-1234-5678"));
    assertEquals("tel:050400000001", ContactAliases.aliasKey("0504-0000-0001"));
    assertEquals("tel:050400000001", ContactAliases.aliasKey("050400000001"));
    assertEquals("name:김민수", ContactAliases.aliasKey(" 김민수 "));
    assertEquals("", ContactAliases.aliasKey(""));
  }

  @Test
  public void detectsTollFreeAndBusinessNumbers() {
    assertTrue(ContactAliases.isTollFreeOrBusiness("0800000000"));
    assertTrue(ContactAliases.isTollFreeOrBusiness("080-000-0000"));
    assertTrue(ContactAliases.isTollFreeOrBusiness("1588-1234"));
    assertTrue(ContactAliases.isTollFreeOrBusiness("1544-0000"));
    assertTrue(ContactAliases.isTollFreeOrBusiness("1600-1234"));
    assertTrue(ContactAliases.isTollFreeOrBusiness("1899-1234"));
    assertTrue(ContactAliases.isTollFreeOrBusiness("02-1588-1234"));
    assertTrue(ContactAliases.isTollFreeOrBusiness("0215881234"));

    assertFalse(ContactAliases.isTollFreeOrBusiness("01012345678"));
    assertFalse(ContactAliases.isTollFreeOrBusiness("010-1234-5678"));
    assertFalse(ContactAliases.isTollFreeOrBusiness("031-123-4567"));
    assertFalse(ContactAliases.isTollFreeOrBusiness("070-1234-5678"));
    assertFalse(ContactAliases.isTollFreeOrBusiness(""));
    assertFalse(ContactAliases.isTollFreeOrBusiness(null));
  }

  @Test
  public void parsesCrispPillSuggestionsFromBulletsQuotesAndNumbering() {
    String reply =
        "1. \"SKT 고객센터\"\n"
            + "- 'SKT 인터넷 장애 상담'\n"
            + "2) **SKT 요금 문의**\n"
            + "\n";
    List<String> out = ContactAliases.parseSuggestions(reply);
    assertEquals(
        Arrays.asList("SKT 고객센터", "SKT 인터넷 장애 상담", "SKT 요금 문의"), out);

    assertEquals(Collections.singletonList("김민수"), ContactAliases.parseSuggestions("이름: 김민수"));
    assertEquals(Collections.singletonList("직원A"), ContactAliases.parseSuggestions("① 직원A"));
    assertEquals(
        Arrays.asList("SKT 고객센터", "SKT 인터넷 상담"),
        ContactAliases.parseSuggestions("SKT 고객센터, SKT 인터넷 상담"));
    assertEquals(
        Arrays.asList("SKT 고객센터", "SKT 인터넷 상담"),
        ContactAliases.parseSuggestions("[\"SKT 고객센터\", \"SKT 인터넷 상담\"]"));
    assertEquals(
        Arrays.asList("SKT 고객센터", "SKT 인터넷 상담"),
        ContactAliases.parseSuggestions("```json\n[\"SKT 고객센터\", \"SKT 인터넷 상담\"]\n```"));
  }

  @Test
  public void dedupesCapsAtThreeAndShortensLongSuggestions() {
    List<String> dup = ContactAliases.parseSuggestions("SKT 고객센터\nskt 고객센터\nSKT 인터넷 상담\nSKT 요금 안내\nSKT 해지 안내");
    assertEquals(Arrays.asList("SKT 고객센터", "SKT 인터넷 상담", "SKT 요금 안내"), dup);

    String longName = "아주아주아주아주아주아주아주아주아주 긴 이름";
    List<String> one = ContactAliases.parseSuggestions(longName);
    assertEquals(1, one.size());
    assertTrue(one.get(0).length() <= ContactAliases.MAX_LEN);
    assertTrue(one.get(0).endsWith("…"));
    assertFalse(one.get(0).contains("\n"));

    assertTrue(ContactAliases.parseSuggestions(null).isEmpty());
    assertTrue(ContactAliases.parseSuggestions("   ").isEmpty());
    assertTrue(ContactAliases.parseSuggestions("\n\n\"\"\n- \n").isEmpty());
  }

  @Test
  public void picksFirstEnabledReadyTextEngineInPriorityOrder() {
    String csv = "deepgram,openai,gemini,groq";
    Set<String> enabled = new LinkedHashSet<>(Arrays.asList("groq", "gemini", "openai"));
    Set<String> keys = new LinkedHashSet<>(Arrays.asList("groq", "gemini"));
    // Deepgram은 글 전용이 아니어서 건너뛰고, openai는 키가 없어 건너뛰고, gemini가 첫 순위.
    assertEquals("gemini", ContactAliases.pickTextEngine(csv, enabled, keys));

    // 1순위 groq이 꺼져 있으면 켜져 있고 키가 있는 gemini로 넘어간다.
    assertEquals(
        "gemini",
        ContactAliases.pickTextEngine(
            "groq,gemini", new LinkedHashSet<>(Collections.singletonList("gemini")), keys));
    // 모두 꺼져 있거나 Deepgram만 있으면 빈 값(꺼진 엔진은 절대 부르지 않는다).
    assertEquals(
        "", ContactAliases.pickTextEngine("groq,gemini", Collections.emptySet(), keys));
    assertEquals(
        "",
        ContactAliases.pickTextEngine(
            "deepgram", Collections.singleton("deepgram"), Collections.singleton("deepgram")));
  }

  @Test
  public void recommendationGuardRequiresUnsavedPhoneAndReadyTextEngineInOnlineMode() {
    assertTrue(
        ContactAliases.recommendAllowed(
            true, false, false, false, true, "gemini", true, true));
    assertFalse(
        ContactAliases.recommendAllowed(
            false, false, false, false, true, "gemini", true, true));
    assertFalse(
        ContactAliases.recommendAllowed(
            true, true, false, false, true, "gemini", true, true));
    assertFalse(
        ContactAliases.recommendAllowed(
            true, false, true, false, true, "gemini", true, true));
    assertFalse(
        ContactAliases.recommendAllowed(
            true, false, false, true, true, "gemini", true, true));
    assertFalse(
        ContactAliases.recommendAllowed(
            true, false, false, false, false, "gemini", true, true));
    assertFalse(
        ContactAliases.recommendAllowed(
            true, false, false, false, true, "gemini", false, true));
    assertFalse(
        ContactAliases.recommendAllowed(
            true, false, false, false, true, "gemini", true, false));
    assertFalse(
        ContactAliases.recommendAllowed(
            true, false, false, false, true, "", true, true));
  }

  @Test
  public void businessPromptPrefersOrganizationAndUserPromptUsesTextOnlyTranscript() {
    String business = ContactAliases.buildSystemPrompt(true);
    String personal = ContactAliases.buildSystemPrompt(false);
    assertTrue(business.contains("SKT 고객센터"));
    assertTrue(business.contains("상담원"));
    assertNotEquals(business, personal);
    assertTrue(personal.contains("지어내지"));
    assertFalse(business.contains("오디오"));

    String raw =
        "요약: 자동이체 안내\n"
            + "파일: 통화 녹음 0800000000\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:02] 상대: 고객센터입니다\n[00:05] 나: 인터넷이 끊겨요";
    String snippet = ContactAliases.transcriptSnippet(raw);
    assertFalse(snippet.contains("요약:"));
    assertTrue(snippet.contains("[00:02] 상대: 고객센터입니다"));
    String user = ContactAliases.buildUserPrompt("080-000-0000", true, snippet);
    assertTrue(user.contains("080-000-0000"));
    assertTrue(user.contains("대표·사업자 번호"));
    assertTrue(user.contains("고객센터입니다"));

    StringBuilder huge = new StringBuilder();
    for (int i = 0; i < 7000; i++) huge.append('가');
    String clipped = ContactAliases.transcriptSnippet(huge.toString());
    assertTrue(clipped.length() <= ContactAliases.MAX_INPUT_CHARS + 12);
    assertTrue(clipped.endsWith("…(뒤 생략)"));
  }
}

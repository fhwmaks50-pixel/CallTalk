package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

public class PhoneLookupTest {
  @Test
  public void freeSearchLinksOpenNaverAndGoogle() {
    String phone = "010-1234-5678";
    assertTrue(PhoneLookup.naverUrl(phone).startsWith("https://search.naver.com/search.naver?query="));
    assertTrue(PhoneLookup.googleUrl(phone).startsWith("https://www.google.com/search?q="));
    String naver = PhoneLookup.naverUrl(phone);
    assertTrue(naver.contains("010-1234-5678"));
    assertTrue(PhoneLookup.googleUrl(phone).contains("010-1234-5678"));
    assertEquals("\"010-1234-5678\"", PhoneLookup.searchQuery(" 010-1234-5678 "));
    assertEquals("", PhoneLookup.searchQuery(null));
  }

  @Test
  public void confirmsOnlyConfidentBusinessName() {
    assertEquals("행복갈비 본점", PhoneLookup.parseConfirmed("행복갈비 본점"));
    assertEquals("행복갈비", PhoneLookup.parseConfirmed("**이름:** 행복갈비"));
    assertEquals("SKT 고객센터", PhoneLookup.parseConfirmed("\"SKT 고객센터\""));
    assertEquals("", PhoneLookup.parseConfirmed("UNKNOWN"));
    assertEquals("", PhoneLookup.parseConfirmed("알 수 없음"));
    assertEquals("", PhoneLookup.parseConfirmed("확인되지 않습니다"));
    assertEquals("", PhoneLookup.parseConfirmed("010-1234-5678"));
    assertEquals("", PhoneLookup.parseConfirmed(""));
    assertEquals("", PhoneLookup.parseConfirmed(null));
  }

  @Test
  public void webPromptAsksSearchAndAllowsUnknown() {
    String prompt = PhoneLookup.webPrompt("010-1234-5678");
    assertTrue(prompt.contains("010-1234-5678"));
    assertTrue(prompt.contains("구글 검색"));
    assertTrue(prompt.contains(PhoneLookup.UNKNOWN));
    assertTrue(prompt.contains("추측하지 마세요"));
  }

  @Test
  public void payloadUsesGoogleSearchToolAndLowTemperature() throws Exception {
    JSONObject payload = PhoneLookup.searchPayload("010-1234-5678");
    JSONObject tool = payload.getJSONArray("tools").getJSONObject(0);
    assertTrue(tool.has("google_search"));
    assertEquals(0, payload.getJSONObject("generationConfig").optDouble("temperature"), 0.0001);
    String text =
        payload
            .getJSONArray("contents")
            .getJSONObject(0)
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text");
    assertTrue(text.contains("010-1234-5678"));
  }

  @Test
  public void groundedRequiresSearchEvidence() throws Exception {
    JSONObject withChunks =
        new JSONObject(
            "{\"candidates\":[{\"groundingMetadata\":{\"groundingChunks\":[{\"web\":{\"title\":\"행복갈비\",\"uri\":\"https://example.com\"}}]}}]}");
    assertTrue(PhoneLookup.grounded(withChunks));
    JSONObject withQueries =
        new JSONObject(
            "{\"candidates\":[{\"groundingMetadata\":{\"webSearchQueries\":[\"010-1234-5678\"]}}]}");
    assertTrue(PhoneLookup.grounded(withQueries));
    JSONObject noMeta = new JSONObject("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"행복갈비\"}]}}]}");
    assertFalse(PhoneLookup.grounded(noMeta));
    JSONObject emptyChunks =
        new JSONObject("{\"candidates\":[{\"groundingMetadata\":{\"groundingChunks\":[]}}]}");
    assertFalse(PhoneLookup.grounded(emptyChunks));
    assertFalse(PhoneLookup.grounded(null));
  }
}

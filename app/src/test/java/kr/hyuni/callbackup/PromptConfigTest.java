package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.json.*;
import org.junit.Test;

public class PromptConfigTest {
  @Test
  public void basePromptsAreCompleteWithoutServer() {
    PromptConfig cfg = PromptConfig.defaults();
    assertTrue(cfg.version > 0);
    assertEquals(30, cfg.maxCandidates);
    for (String section : PromptConfig.SECTIONS) {
      assertEquals("", cfg.extra(section));
      String prompt = cfg.prompt(section);
      assertFalse(section, prompt.isEmpty());
      assertFalse(section, prompt.contains(PromptConfig.EXTRA_HEADER));
    }
    assertTrue(cfg.prompt("transcribe").contains("구분선"));
    assertTrue(cfg.prompt("search").contains("JSON"));
    assertTrue(cfg.prompt("correct").contains("구분선"));
    assertTrue(cfg.prompt("summary").contains("요약"));
    assertTrue(cfg.prompt("speaker").contains("나"));
    assertTrue(cfg.newerThan(null));
    assertTrue(PromptConfig.defaults().toJson().length() > 0);
  }

  @Test
  public void basePromptsRestoreTruncatedFirstGreetingOnly() {
    String rule = "맨 첫 줄이 인사말의 앞부분이 잘려 조각만 남은 경우에만 보정";
    for (String section : new String[] {"correct", "transcribe"}) {
      String prompt = PromptConfig.defaults().prompt(section);
      assertTrue(section, prompt.contains(rule));
      assertTrue(section, prompt.contains("하세요."));
      assertTrue(section, prompt.contains("안녕하세요."));
      assertTrue(section, prompt.contains("여보세요."));
      assertTrue(section, prompt.contains("첫 줄이 아니거나 다른 내용이면 적용하지"));
    }
    assertFalse(PromptConfig.defaults().prompt("search").contains("안녕하세요"));
  }

  @Test
  public void parsesServerExtras() {
    String json =
        "{\"version\":3,\"maxCandidates\":24,"
            + "\"transcribe\":{\"extra\":\"'민수'는 '민수'로 적는다.\"},"
            + "\"search\":{\"extra\":\"예약 관련 통화를 먼저 본다.\"},"
            + "\"summary\":{\"extra\":\"\"}}";
    PromptConfig cfg = PromptConfig.parse(json);
    assertNotNull(cfg);
    assertEquals(3, cfg.version);
    assertEquals(24, cfg.maxCandidates);
    assertEquals("'민수'는 '민수'로 적는다.", cfg.extra("transcribe"));
    assertEquals("예약 관련 통화를 먼저 본다.", cfg.extra("search"));
    assertEquals("", cfg.extra("summary"));
    assertEquals("", cfg.extra("correct"));
    assertEquals("", cfg.extra("speaker"));
    assertTrue(cfg.newerThan(PromptConfig.defaults()));
    assertFalse(PromptConfig.defaults().newerThan(cfg));
    // Round trip through the cached JSON body keeps extras and empty sections.
    PromptConfig again = PromptConfig.parse(cfg.toJson());
    assertNotNull(again);
    assertEquals(3, again.version);
    assertEquals(24, again.maxCandidates);
    assertEquals("'민수'는 '민수'로 적는다.", again.extra("transcribe"));
    assertEquals("예약 관련 통화를 먼저 본다.", again.extra("search"));
  }

  @Test
  public void extraIsAppendedAfterBaseWithFormatGuard() {
    PromptConfig cfg =
        PromptConfig.parse(
            "{\"version\":2,\"transcribe\":{\"extra\":\"갈비 예약 통화의 인사말은 그대로 둔다.\"}}");
    assertNotNull(cfg);
    String prompt = cfg.prompt("transcribe");
    assertTrue(prompt.startsWith(PromptConfig.TRANSCRIBE_BASE));
    assertTrue(prompt.contains(PromptConfig.EXTRA_HEADER));
    assertTrue(prompt.contains("갈비 예약 통화의 인사말은 그대로 둔다."));
    assertTrue(prompt.endsWith(PromptConfig.EXTRA_FOOTER));
    assertTrue(PromptConfig.EXTRA_FOOTER.contains("형식"));
    // Sections without extra stay exactly the base prompt.
    assertEquals(PromptConfig.CORRECT_BASE, cfg.prompt("correct"));
    // combine ignores blank extra and caps huge extras.
    assertEquals(PromptConfig.TRANSCRIBE_BASE, PromptConfig.combine(PromptConfig.TRANSCRIBE_BASE, "  "));
    String huge = PromptConfig.combine("base", "x".repeat(5000));
    assertTrue(huge.length() < 5000);
  }

  @Test
  public void invalidOrMissingConfigFallsBackToDefaults() {
    assertNull(PromptConfig.parse(null));
    assertNull(PromptConfig.parse(""));
    assertNull(PromptConfig.parse("not json"));
    assertNull(PromptConfig.parse("{\"transcribe\":{\"extra\":\"x\"}}"));
    assertNull(PromptConfig.parse("{\"version\":0,\"search\":{\"extra\":\"x\"}}"));
    assertEquals(PromptConfig.SEARCH_BASE, PromptConfig.pick(null).prompt("search"));
    assertEquals(PromptConfig.SEARCH_BASE, PromptConfig.pick("{broken").prompt("search"));
    // Out-of-range candidate limits clamp back to the default.
    PromptConfig clamp =
        PromptConfig.parse("{\"version\":2,\"maxCandidates\":999,\"search\":{\"extra\":\"r\"}}");
    assertNotNull(clamp);
    assertEquals(PromptConfig.DEFAULT_CANDIDATES, clamp.maxCandidates);
    // A plain string section is tolerated as the extra text.
    PromptConfig loose = PromptConfig.parse("{\"version\":2,\"speaker\":\"존댓말을 유지한다\"}");
    assertNotNull(loose);
    assertEquals("존댓말을 유지한다", loose.extra("speaker"));
  }

  @Test
  public void searchPromptCarriesQuestionAndCandidates() throws Exception {
    PromptConfig cfg = PromptConfig.defaults();
    List<AiSearch.Candidate> candidates =
        Collections.singletonList(
            new AiSearch.Candidate("c1", "id-1", "민수❤️", "2026.12.21 21:30", "예약 확인", "[00:05] 상대: 네"));
    JSONArray json = AiSearch.toJson(candidates);
    String prompt = cfg.buildSearchPrompt("갈비 예약", json);
    assertTrue(prompt.contains("갈비 예약"));
    assertTrue(prompt.contains("c1"));
    assertTrue(prompt.contains("민수❤️"));
    assertEquals(cfg.prompt("search"), cfg.getSearchRule());
  }
}

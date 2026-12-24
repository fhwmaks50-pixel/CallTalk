package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.junit.Test;

public class AiAskTest {
  @Test
  public void everyEngineHasItsOwnPromptWithRequiredSentence() {
    Set<String> seen = new HashSet<>();
    for (String e : EngineSettings.ENGINES) {
      String p = AiAsk.prompt(e);
      assertFalse(e + " prompt", p.trim().isEmpty());
      assertTrue(e + " required sentence", p.contains(AiAsk.PHONE_FALLBACK));
      assertTrue(e + " app name", p.contains("CallTalk"));
      assertTrue(e + " api key", p.contains("API 키"));
      assertTrue(e + " page name", p.contains(EngineSettings.siteName(e)));
      assertTrue(e + " page url", p.contains(EngineSettings.site(e)));
      assertTrue(e + " free/paid note", p.contains("무료") || p.contains("유료"));
      assertTrue(e + " asks handover", p.contains("부탁") || p.contains("전달해 주세요"));
      assertTrue(e + " safe delivery", p.contains(AiAsk.HANDOVER_EXTRA_SAFE));
      assertTrue(e + " reasonably short", p.length() < 1200);
      assertTrue(e + " distinct", seen.add(p));
    }
    assertEquals(4, seen.size());
  }

  @Test
  public void eachPromptMentionsItsOwnServiceAndPlanCaveat() {
    assertTrue(AiAsk.prompt(EngineSettings.GEMINI).contains("Gemini"));
    assertTrue(AiAsk.prompt(EngineSettings.GEMINI).contains("무료"));
    assertTrue(AiAsk.prompt(EngineSettings.GROQ).contains("Groq"));
    assertTrue(AiAsk.prompt(EngineSettings.GROQ).contains("무료"));
    assertTrue(AiAsk.prompt(EngineSettings.DEEPGRAM).contains("Deepgram"));
    assertTrue(AiAsk.prompt(EngineSettings.DEEPGRAM).contains("$200"));
    assertTrue(AiAsk.prompt(EngineSettings.DEEPGRAM).contains("유료"));
    assertTrue(AiAsk.prompt(EngineSettings.OPENAI).contains("OpenAI"));
    assertTrue(AiAsk.prompt(EngineSettings.OPENAI).contains("유료"));
    // 다른 엔진 이름이 섞여 들어가지 않는다.
    assertFalse(AiAsk.prompt(EngineSettings.GEMINI).contains("Deepgram"));
    assertFalse(AiAsk.prompt(EngineSettings.GROQ).contains("OpenAI"));
    assertFalse(AiAsk.prompt(EngineSettings.OPENAI).contains("Gemini"));
  }

  @Test
  public void whisperAndUnknownEnginesHaveNoPrompt() {
    assertEquals("", AiAsk.prompt(EngineSettings.WHISPER));
    assertEquals("", AiAsk.prompt(""));
    assertEquals("", AiAsk.prompt(null));
    assertEquals("", AiAsk.prompt("unknown"));
  }

  @Test
  public void promptContainsNoPrivateToolsOrPersonalInfo() {
    String[] banned = {
      "피클",
      "pickle",
      "금고",
      "vault",
      "supabase",
      "mudeung",
      "무등",
      "hyuni",
      "김정현",
      "fhwmaks",
      "r2.dev",
      "내부 명령",
      "비공개 도구"
    };
    for (String e : EngineSettings.ENGINES) {
      String low = AiAsk.prompt(e).toLowerCase(Locale.ROOT);
      for (String b : banned) assertFalse(e + " contains " + b, low.contains(b.toLowerCase(Locale.ROOT)));
    }
  }

  @Test
  public void dialogCopyAndTitlesAreFriendly() {
    assertEquals("내 AI에게 부탁하기", AiAsk.BUTTON);
    assertTrue(AiAsk.COPIED_MESSAGE.contains("사용 중인 AI에게 붙여넣어 주세요."));
    assertTrue(AiAsk.FAILED_MESSAGE.contains("복사"));
    assertEquals("Gemini · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.GEMINI));
    assertEquals("ChatGPT · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.OPENAI));
    assertEquals("Deepgram · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.DEEPGRAM));
    assertEquals("Groq · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.GROQ));
    assertEquals(AiAsk.TITLE, AiAsk.dialogTitle(""));
    assertFalse(AiAsk.HINT.trim().isEmpty());
    assertFalse(AiAsk.CLIP_LABEL.trim().isEmpty());
  }
}

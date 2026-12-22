package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class KeyGuideTest {
  @Test
  public void everyEngineHasOrderedStepsIncludingGemini() {
    for (String e : EngineSettings.ENGINES) {
      String[] steps = KeyGuide.steps(e);
      assertTrue(e + " steps", steps.length >= 3);
      assertEquals(steps.length, KeyGuide.count(e));
      for (int i = 0; i < steps.length; i++) assertFalse(steps[i].trim().isEmpty());
    }
    assertTrue(KeyGuide.steps(EngineSettings.GEMINI)[0].contains("Google"));
    assertTrue(KeyGuide.steps(EngineSettings.GROQ)[0].contains("Groq"));
    assertTrue(KeyGuide.steps(EngineSettings.DEEPGRAM)[0].contains("Deepgram"));
    assertTrue(KeyGuide.steps(EngineSettings.OPENAI)[0].contains("OpenAI"));
    assertTrue(KeyGuide.steps(EngineSettings.GEMINI)[3].contains("AIza"));
    assertTrue(KeyGuide.steps(EngineSettings.GROQ)[3].contains("gsk_"));
    assertTrue(KeyGuide.steps(EngineSettings.OPENAI)[3].contains("sk-"));
  }

  @Test
  public void stepNavigationClampsAtEnds() {
    assertEquals(1, KeyGuide.nextStep(0, 5));
    assertEquals(4, KeyGuide.nextStep(4, 5));
    assertEquals(4, KeyGuide.nextStep(99, 5));
    assertEquals(0, KeyGuide.nextStep(-3, 5));
    assertEquals(0, KeyGuide.nextStep(0, 0));
    assertEquals(2, KeyGuide.skipStep(1, 5));
    assertEquals(4, KeyGuide.skipStep(4, 5));
  }

  @Test
  public void nextLabelSwitchesToFinishOnLastStep() {
    assertEquals("다음", KeyGuide.nextLabel(0, 5));
    assertEquals("다음", KeyGuide.nextLabel(3, 5));
    assertTrue(KeyGuide.nextLabel(4, 5).contains("앱으로"));
  }

  @Test
  public void titleShowsProgressAndGeminiUrlIsAiStudio() {
    assertEquals("Gemini 키 발급 안내  1/5", KeyGuide.title(EngineSettings.GEMINI, 0, 5));
    assertEquals("https://aistudio.google.com/apikey", EngineSettings.site(EngineSettings.GEMINI));
  }

  @Test
  public void clipboardPatternDetectsKeysForGuideEngines() {
    assertEquals(
        EngineSettings.GEMINI,
        CopyCheck.detect("AIzaSyA1234567890abcdefghijklmnopqrstu", EngineSettings.GEMINI));
    assertEquals(
        EngineSettings.GROQ,
        CopyCheck.detect("gsk_1234567890abcdefghijklmnopqrstuvwxyz", EngineSettings.GROQ));
    assertEquals(
        EngineSettings.OPENAI,
        CopyCheck.detect("sk-proj-1234567890abcdefghijklmnop", EngineSettings.OPENAI));
    // Deepgram 은 안내 중인 엔진일 때만 40자 hex 를 키로 본다.
    assertEquals(
        EngineSettings.DEEPGRAM,
        CopyCheck.detect("abcdefghijklmnopqrstuvwxyz0123456789ABCD", EngineSettings.DEEPGRAM));
    assertEquals("", CopyCheck.detect("abcdefghijklmnopqrstuvwxyz0123456789ABCD", ""));
  }
}

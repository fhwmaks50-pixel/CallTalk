package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class AiGuideTest {
  @Test
  public void fiveEnginesInConfirmedOrder() {
    List<AiGuide.Card> cards = AiGuide.cards(false, false);
    assertEquals(5, cards.size());
    assertEquals("Gemini", cards.get(0).name);
    assertEquals("Deepgram", cards.get(1).name);
    assertEquals("Groq", cards.get(2).name);
    assertEquals("ChatGPT (OpenAI)", cards.get(3).name);
    assertEquals("온디바이스 (로컬 whisper.cpp)", cards.get(4).name);
  }

  @Test
  public void copyMatchesConfirmedWording() {
    assertEquals("AI 대화 정리 설정", AiGuide.TITLE);
    List<AiGuide.Card> cards = AiGuide.cards(false, false);

    AiGuide.Card gemini = AiGuide.find(cards, AiGuide.GEMINI);
    assertNotNull(gemini);
    assertEquals(
        "무료로 쓸 수 있는 범위가 넉넉하고 한국어 맥락 파악과 화자 구분이 자연스러워요.", gemini.pros);
    assertEquals("무료 한도를 넘으면 잠시 멈출 수 있어요.", gemini.cons);

    AiGuide.Card deepgram = AiGuide.find(cards, AiGuide.DEEPGRAM);
    assertNotNull(deepgram);
    assertTrue(deepgram.pros.contains("빠르고"));
    assertTrue(deepgram.pros.contains("화자 구분이 안정적"));
    assertTrue(deepgram.cons.contains("유료 크레딧"));

    AiGuide.Card groq = AiGuide.find(cards, AiGuide.GROQ);
    assertNotNull(groq);
    assertTrue(groq.pros.contains("정말 빠르게"));
    assertTrue(groq.cons.contains("화자 구분이 아쉬울 수 있어요"));

    AiGuide.Card openai = AiGuide.find(cards, AiGuide.OPENAI);
    assertNotNull(openai);
    assertTrue(openai.pros.contains("대화 요약과 문맥"));
    assertTrue(openai.cons.contains("API 비용"));

    AiGuide.Card whisper = AiGuide.find(cards, AiGuide.WHISPER);
    assertNotNull(whisper);
    assertEquals(
        "외부로 통화기록이 전송되지 않고 내부에서 처리해서 외부 유출 없이 안전해요. (무료·오프라인)",
        whisper.pros);
    assertEquals(
        "배터리 소모가 클 수 있고, 화자 구분이 안 되며 전사 품질이 떨어질 수 있어요.", whisper.cons);
  }

  @Test
  public void stepBodyIsProsThenCons() {
    for (AiGuide.Card c : AiGuide.cards(true, true)) {
      String body = AiGuide.stepBody(c);
      assertTrue(body.startsWith("장점 · " + c.pros));
      assertTrue(body.contains("\n단점 · " + c.cons));
    }
    AiGuide.Card whisper = AiGuide.find(AiGuide.cards(false, false), AiGuide.WHISPER);
    assertTrue(AiGuide.stepBody(whisper).endsWith(whisper.note));
  }

  @Test
  public void onDeviceNoteReflectsMissingNativeEngineHonestly() {
    AiGuide.Card neither =
        AiGuide.find(AiGuide.cards(false, false), AiGuide.WHISPER);
    assertNotNull(neither.note);
    assertTrue(neither.note.contains("모델 파일과 네이티브 엔진"));
    AiGuide.Card modelOnly = AiGuide.find(AiGuide.cards(false, true), AiGuide.WHISPER);
    assertNotNull(modelOnly.note);
    assertTrue(modelOnly.note.contains("네이티브 엔진"));
    AiGuide.Card ready = AiGuide.find(AiGuide.cards(true, true), AiGuide.WHISPER);
    assertNull(ready.note);
    AiGuide.Card noModel = AiGuide.find(AiGuide.cards(true, false), AiGuide.WHISPER);
    assertTrue(noModel.note.contains("내려받아야"));
  }

  @Test
  public void tourIsThirteenStepsWithFiveAiCards() {
    // 1~8/13 가짜 화면 + 9~13/13 실제 AI 대화 정리 설정 카드 5개 = 13.
    assertEquals(13, TutorialDemo.DEMO_STEPS + AiGuide.STEP_COUNT);
    assertEquals(TutorialDemo.STEP_COUNT, TutorialDemo.DEMO_STEPS + AiGuide.STEP_COUNT);
    assertEquals(5, AiGuide.STEP_COUNT);
  }

  @Test
  public void forbiddenPhraseIsNeverPresent() {
    StringBuilder all = new StringBuilder(AiGuide.TITLE);
    for (AiGuide.Card c : AiGuide.cards(false, false)) {
      all.append(c.name).append(c.pros).append(c.cons).append(c.note == null ? "" : c.note);
      all.append(AiGuide.stepBody(c));
    }
    assertFalse(all.toString().contains("뒤에서" + " 진행"));
    assertFalse(all.toString().contains("뒤에서" + " 진행 중" + "이에요"));
  }
}

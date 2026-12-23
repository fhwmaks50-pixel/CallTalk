package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class TutorialDemoTest {
  @Test
  public void demoListHasFourPlusCallsWithAiAndContactExamples() {
    assertTrue(TutorialDemo.CALLS.length >= 4);
    int ai = 0, plain = 0;
    boolean hasFocus = false;
    for (TutorialDemo.Call c : TutorialDemo.CALLS) {
      if (c.ai) ai++;
      else plain++;
      if (TutorialDemo.FOCUS_CALL.equals(c.name)) {
        hasFocus = true;
        assertTrue("3~4단계에서 비추는 줄은 AI 마크가 있어야 한다", c.ai);
      }
      assertNotNull(c.preview);
      assertNotNull(c.when);
    }
    assertTrue(ai >= 2);
    assertTrue(plain >= 2);
    assertTrue(hasFocus);
    assertEquals("열쇠 수리점", TutorialDemo.FOCUS_CALL);
  }

  @Test
  public void demoRoomHasBothSpeakersAndAiName() {
    assertEquals("열쇠 수리점", TutorialDemo.ROOM_NAME);
    boolean mine = false, other = false;
    for (TutorialDemo.Bubble b : TutorialDemo.BUBBLES) {
      if (b.mine) mine = true;
      else other = true;
    }
    assertTrue(mine && other);
    assertEquals(13, TutorialDemo.STEP_COUNT);
    assertEquals(8, TutorialDemo.DEMO_STEPS);
  }

  @Test
  public void stepCopyMatchesBrief() {
    assertEquals(8, TutorialDemo.TITLES.length);
    assertEquals(8, TutorialDemo.BODIES.length);
    assertEquals("상단 바: 찾기와 설정", TutorialDemo.TITLES[0]);
    assertEquals("통화 목록 새로고침", TutorialDemo.TITLES[1]);
    assertEquals("연락처 & AI 이름 추천", TutorialDemo.TITLES[2]);
    assertTrue(TutorialDemo.BODIES[2].contains("AI가 지어 준 이름 옆엔 AI 마크가 붙고"));
    assertEquals("대화방 들어가기", TutorialDemo.TITLES[3]);
    assertEquals("이 대화방을 눌러 들어가 보세요.", TutorialDemo.BODIES[3]);
    assertEquals("말풍선 탭해서 재생", TutorialDemo.TITLES[4]);
    assertEquals("말풍선을 누르면 그 시각부터 바로 재생돼요.", TutorialDemo.BODIES[4]);
    assertEquals("말풍선 길게 눌러 수정", TutorialDemo.TITLES[5]);
    assertEquals("길게 누르면 내용이나 화자를 수정할 수 있어요.", TutorialDemo.BODIES[5]);
    assertTrue(TutorialDemo.BODIES[6].contains("🔍로 대화 검색"));
    assertTrue(TutorialDemo.BODIES[6].contains("≡ 메뉴에서 나↔상대 화자 뒤집기"));
    assertTrue(TutorialDemo.BODIES[6].contains("다시 정리"));
    assertEquals("하단 미니 플레이어 / AI 별칭", TutorialDemo.TITLES[7]);
    assertEquals("여기서 재생을 조절하고 대화를 편하게 이어 볼 수 있어요.", TutorialDemo.BODIES[7]);
  }

  @Test
  public void copyNeverMentionsForbiddenPhraseOrMissingFlipButton() {
    StringBuilder all = new StringBuilder();
    for (String s : TutorialDemo.TITLES) all.append(s);
    for (String s : TutorialDemo.BODIES) all.append(s);
    assertFalse(all.toString().contains("뒤에서" + " 진행"));
    assertFalse("실제 화면에 없는 ⇄ 버튼을 안내하면 안 된다", all.toString().contains("⇄"));
  }
}

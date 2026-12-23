package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class TutorialLayoutTest {
  @Test
  public void topMarginStaysInsideSafeArea() {
    // 1000px overlay, 300px card, safeTop 40, safeBottom 60, gap 14
    assertEquals(54, TutorialLayout.topMargin(1000, 300, 20, 40, 60, 14)); // clamped below status bar
    assertEquals(114, TutorialLayout.topMargin(1000, 300, 100, 40, 60, 14)); // target bottom + gap
    assertEquals(626, TutorialLayout.topMargin(1000, 300, 900, 40, 60, 14)); // above bottom safe area
  }

  @Test
  public void bottomMarginStaysInsideSafeArea() {
    assertEquals(414, TutorialLayout.bottomMargin(1000, 300, 600, 40, 60, 14));
    assertEquals(646, TutorialLayout.bottomMargin(1000, 300, 10, 40, 60, 14)); // clamped to top safe
    assertEquals(74, TutorialLayout.bottomMargin(1000, 300, 990, 40, 60, 14)); // clamped above nav bar
  }

  @Test
  public void fullScreenTargetUsesBasePosition() {
    assertTrue(TutorialLayout.fullScreenTarget(0, 1000, 1000, 40, 60));
    assertTrue(TutorialLayout.fullScreenTarget(100, 980, 1000, 40, 60));
    assertFalse(TutorialLayout.fullScreenTarget(300, 360, 1000, 40, 60));
    assertEquals(84, TutorialLayout.baseBottom(60, 24));
  }

  @Test
  public void oldListBugNoLongerPushesCardBehindStatusBar() {
    // 예전: list 전체(top=100, bottom=1900)를 대상으로 bottomMargin = oh - top + 14 = 1914 로
    // 계산돼 카드가 화면 위로 밀렸다. 이제는 큰 대상으로 판정해 기본 하단 자리에 둔다.
    int oh = 2000, ch = 400, safeTop = 50, safeBottom = 70;
    assertTrue(TutorialLayout.fullScreenTarget(100, 1900, oh, safeTop, safeBottom));
    int base = TutorialLayout.baseBottom(safeBottom, 24);
    assertTrue(oh - base - ch >= safeTop);
    // 그래도 만약 top/bottom 계산을 쓰더라도 안전 영역을 벗어나지 않는다.
    int bm = TutorialLayout.bottomMargin(oh, ch, 100, safeTop, safeBottom, 14);
    assertTrue(bm <= oh - ch - safeTop - 14);
    int tm = TutorialLayout.topMargin(oh, ch, 1900, safeTop, safeBottom, 14);
    assertTrue(tm >= safeTop + 14);
    assertTrue(tm + ch <= oh - safeBottom);
  }

  @Test
  public void clampHandlesInvertedRange() {
    assertEquals(30, TutorialLayout.clamp(10, 30, 50));
    assertEquals(50, TutorialLayout.clamp(99, 30, 50));
    assertEquals(40, TutorialLayout.clamp(40, 30, 50));
  }
}

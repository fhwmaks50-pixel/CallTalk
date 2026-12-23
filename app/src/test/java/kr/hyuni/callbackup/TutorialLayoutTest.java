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

  @Test
  public void localInsetAvoidsDoublePadding() {
    // edge-to-edge: 뷰가 창 맨 위(0)에 있으면 상태바 높이만큼 패딩이 필요하다.
    assertEquals(80, TutorialLayout.localInset(80, 0));
    // 부모가 이미 상태바 아래(80)에 뷰를 둔 경우(예: fitsSystemWindows) 중복 패딩은 0.
    assertEquals(0, TutorialLayout.localInset(80, 80));
    assertEquals(0, TutorialLayout.localInset(80, 200));
    // 인셋이 0 으로 들어온 경우.
    assertEquals(0, TutorialLayout.localInset(0, 0));
  }

  @Test
  public void localEndInsetAvoidsDoublePaddingAtBottom() {
    // edge-to-edge: 뷰가 창 맨 아래(2000)까지 닿으면 내비게이션 바 높이만큼 패딩.
    assertEquals(60, TutorialLayout.localEndInset(60, 2000, 2000));
    // 이미 내비게이션 바 위(1940)에서 끝나면 패딩 0.
    assertEquals(0, TutorialLayout.localEndInset(60, 2000, 1940));
    // 크기를 아직 모를 때(windowSize 0)는 인셋을 그대로 쓴다.
    assertEquals(60, TutorialLayout.localEndInset(60, 0, 0));
  }

  @Test
  public void stepLabelUsesSingleThirteenStepNumbering() {
    // Inbox 1~8/13
    assertEquals("1 / 13", TutorialLayout.stepLabel(0, 0, 13));
    assertEquals("8 / 13", TutorialLayout.stepLabel(7, 0, 13));
    // MainActivity 9~13/13 (displayOffset 8)
    assertEquals("9 / 13", TutorialLayout.stepLabel(0, 8, 13));
    assertEquals("13 / 13", TutorialLayout.stepLabel(4, 8, 13));
  }
}

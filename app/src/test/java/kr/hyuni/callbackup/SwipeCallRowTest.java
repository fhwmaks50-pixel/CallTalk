package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class SwipeCallRowTest {
  @Test
  public void swipeStartsOnlyOnClearRightwardHorizontalDrag() {
    assertTrue(SwipeCallRow.passesSwipeStart(40f, 4f, 12));
    assertTrue(SwipeCallRow.passesSwipeStart(40f, -20f, 12));
    // 오른쪽이 아니면 스와이프 아님(왼쪽 밀기·세로 스크롤·작은 떨림)
    assertFalse(SwipeCallRow.passesSwipeStart(-40f, 0f, 12));
    assertFalse(SwipeCallRow.passesSwipeStart(10f, 0f, 12));
    assertFalse(SwipeCallRow.passesSwipeStart(40f, 40f, 12));
    assertFalse(SwipeCallRow.passesSwipeStart(0f, 60f, 12));
  }

  @Test
  public void dialsOnlyAfterAConfirmedSwipePastThreshold() {
    int reveal = 264;
    assertTrue(SwipeCallRow.shouldDial(true, reveal * 0.55f, reveal));
    assertTrue(SwipeCallRow.shouldDial(true, reveal, reveal));
    assertFalse(SwipeCallRow.shouldDial(true, reveal * 0.54f, reveal));
    assertFalse(SwipeCallRow.shouldDial(true, 0f, reveal));
    // 스와이프가 아닌 일반 탭에서는 아무리 이동값이 남아 있어도 전화를 걸지 않는다.
    assertFalse(SwipeCallRow.shouldDial(false, reveal, reveal));
    assertFalse(SwipeCallRow.shouldDial(false, reveal * 0.55f, reveal));
  }

  @Test
  public void onlySmallMovementCountsAsTap() {
    assertTrue(SwipeCallRow.isTap(3f, 4f, 16));
    assertTrue(SwipeCallRow.isTap(-10f, 12f, 16));
    // 왼쪽으로 길게 밀었다가 떼면 탭이 아니다(대화방 열기 오인 방지).
    assertFalse(SwipeCallRow.isTap(-60f, 0f, 16));
    assertFalse(SwipeCallRow.isTap(0f, 80f, 16));
    assertFalse(SwipeCallRow.isTap(40f, 0f, 16));
  }

}

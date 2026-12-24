package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class RoomTabsTest {
  @Test
  public void briefTabsShowForShortCallsToo() {
    // v1.2.0: 5분 제한 해제 — 1분·3분 통화도 듣기 | 브리핑 탭이 보인다.
    assertTrue(RoomTabs.visible(false, 60_000L));
    assertTrue(RoomTabs.visible(false, 180_000L));
    assertTrue(RoomTabs.visible(false, 299_999L));
    assertTrue(RoomTabs.visible(false, 300_000L));
    assertTrue(RoomTabs.visible(false, -1L)); // 길이를 아직 모를 때도 보인다
    assertTrue(RoomTabs.visible(true, 0L));
  }

  @Test
  public void emptyTranscriptStillUsesExistingGuard() {
    assertFalse(RoomTabs.briefable(0));
    assertTrue(RoomTabs.briefable(1));
    assertTrue(RoomTabs.briefable(12));
  }
}

package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class PullRefreshTest {
  @Test
  public void startsOnlyWhenIdleAndNotSelecting() {
    assertTrue(PullRefresh.canStart(false, false));
    assertFalse(PullRefresh.canStart(true, false));
    assertFalse(PullRefresh.canStart(false, true));
    assertFalse(PullRefresh.canStart(true, true));
  }

  @Test
  public void spinnerStopsOnFinishOrFailure() {
    assertTrue(PullRefresh.shouldStop(true, false));
    assertTrue(PullRefresh.shouldStop(false, true));
    assertFalse(PullRefresh.shouldStop(false, false));
  }
}

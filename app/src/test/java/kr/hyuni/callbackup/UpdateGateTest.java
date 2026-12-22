package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class UpdateGateTest {
  @Test
  public void autoCheckInterval() {
    long now = 1_000_000_000L;
    assertTrue(UpdateGate.autoDue(0, now));
    assertFalse(UpdateGate.autoDue(now - 60_000, now));
    assertFalse(UpdateGate.autoDue(now - UpdateGate.AUTO_INTERVAL_MS + 1, now));
    assertTrue(UpdateGate.autoDue(now - UpdateGate.AUTO_INTERVAL_MS, now));
    assertTrue(UpdateGate.autoDue(now + 10_000, now));
  }

  @Test
  public void notifyToggleBlocksOnlyAutomaticChecks() {
    long now = 1_000_000_000L;
    // 기본(켜짐): 간격이 지나면 자동 확인.
    assertTrue(UpdateGate.autoAllowed(true, 0, now));
    assertTrue(UpdateGate.autoAllowed(true, now - UpdateGate.AUTO_INTERVAL_MS, now));
    // 꺼짐: 오래 지났어도 자동 확인하지 않는다.
    assertFalse(UpdateGate.autoAllowed(false, 0, now));
    assertFalse(UpdateGate.autoAllowed(false, now - 2 * UpdateGate.AUTO_INTERVAL_MS, now));
    // 켜져 있어도 간격 전이면 확인하지 않는다.
    assertFalse(UpdateGate.autoAllowed(true, now - 60_000, now));
  }

  @Test
  public void onlyNewerVersionsPrompt() {
    long now = 5_000_000L;
    assertFalse(UpdateGate.shouldPrompt(true, false, "1.0.0", "", 0, now));
    assertFalse(UpdateGate.shouldPrompt(false, false, "0.9.9", "", 0, now));
    assertTrue(UpdateGate.shouldPrompt(false, true, "1.0.1", "", 0, now));
    assertTrue(UpdateGate.shouldPrompt(true, true, "1.0.1", "1.0.1", now - 1_000, now));
  }

  @Test
  public void dismissCooldownBlocksOnlyAutoCheck() {
    long now = 10_000_000L;
    long dismissedAt = now - 60_000;
    // "나중에" suppresses the same version on automatic checks for an hour.
    assertFalse(UpdateGate.shouldPrompt(false, true, "1.0.1", "1.0.1", dismissedAt, now));
    // Manual check in settings always shows it again immediately.
    assertTrue(UpdateGate.shouldPrompt(true, true, "1.0.1", "1.0.1", dismissedAt, now));
    // A newer release still prompts even while the older one is cooling down.
    assertTrue(UpdateGate.shouldPrompt(false, true, "1.0.2", "1.0.1", dismissedAt, now));
    // After the cooldown the automatic prompt returns.
    assertTrue(
        UpdateGate.shouldPrompt(
            false, true, "1.0.1", "1.0.1", now - UpdateGate.DISMISS_COOLDOWN_MS, now));
    // A clock that jumped backwards still keeps the dismissal cooling down.
    assertFalse(UpdateGate.shouldPrompt(false, true, "1.0.1", "1.0.1", now + 5_000, now));
  }
}

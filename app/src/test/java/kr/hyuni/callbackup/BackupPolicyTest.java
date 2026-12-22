package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class BackupPolicyTest {
  @Test
  public void defaultsAreWifiChargingAndTwentyPercent() {
    BackupPolicy.Settings s = BackupPolicy.defaults();
    assertTrue(s.wifiOnly);
    assertTrue(s.chargeOnly);
    assertEquals(20, s.minBattery);
    assertEquals("Wi-Fi에서만 · 충전 중일 때만 · 배터리 20% 이상", s.summary());
  }

  @Test
  public void wifiOnlyBlocksMobileData() {
    BackupPolicy.Settings s = BackupPolicy.of(true, false, 0);
    assertFalse(s.allows(false, true, 90));
    assertTrue(s.allows(true, false, 10));
    assertEquals("Wi-Fi 연결 대기", s.reason(false, true, 90));
    // Mobile data allowed never blocks the network condition.
    assertTrue(BackupPolicy.of(false, false, 0).allows(false, false, 5));
  }

  @Test
  public void chargingOnlyBlocksOnBattery() {
    BackupPolicy.Settings s = BackupPolicy.of(false, true, 0);
    assertFalse(s.allows(false, false, 80));
    assertTrue(s.allows(false, true, 10));
    assertEquals("충전 중 대기", s.reason(false, false, 80));
  }

  @Test
  public void batteryMinimumThresholdsWork() {
    for (int min : new int[] {15, 20, 30}) {
      BackupPolicy.Settings s = BackupPolicy.of(false, false, min);
      assertFalse(min + "%", s.allows(true, true, min - 1));
      assertTrue(min + "%", s.allows(true, true, min));
      assertEquals("배터리 " + min + "% 이상 대기", s.reason(true, true, min - 1));
      // Unknown battery (-1) never blocks by itself.
      assertTrue(s.allows(true, true, -1));
    }
    BackupPolicy.Settings off = BackupPolicy.of(false, false, 0);
    assertTrue(off.allows(true, true, 1));
    assertEquals("사용 안 함", BackupPolicy.batteryLabel(0));
    assertEquals("15% 이상", BackupPolicy.batteryLabel(15));
  }

  @Test
  public void sanitizeAndLabels() {
    assertEquals(20, BackupPolicy.sanitizeBattery(99));
    assertEquals(30, BackupPolicy.sanitizeBattery(30));
    assertEquals("모바일 데이터 허용", BackupPolicy.networkLabel(false));
    assertEquals("배터리 사용 중에도", BackupPolicy.chargeLabel(false));
    assertEquals("Wi-Fi에서만 · 충전 중일 때만", BackupPolicy.summary(true, true, 0));
    assertEquals(
        "모바일 데이터 허용 · 배터리 사용 중에도 · 배터리 15% 이상",
        BackupPolicy.summary(false, false, 15));
    assertTrue(
        BackupPolicy.allows(true, true, 50, true, true, 20));
    assertFalse(
        BackupPolicy.allows(false, true, 50, true, true, 20));
  }
}

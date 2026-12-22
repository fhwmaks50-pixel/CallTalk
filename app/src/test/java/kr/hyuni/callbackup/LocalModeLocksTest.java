package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class LocalModeLocksTest {
  @Test
  public void lockedWheneverDriveIsNotConnected() {
    assertTrue(LocalModeLocks.locked("", true));
    assertTrue(LocalModeLocks.locked("", false));
    assertTrue(LocalModeLocks.locked(null, true));
    assertTrue(LocalModeLocks.locked(null, false));
    assertFalse(LocalModeLocks.locked("user@example.com", false));
    assertTrue(LocalModeLocks.unlocked("user@example.com", false));
    assertFalse(LocalModeLocks.unlocked("", true));
    assertFalse(LocalModeLocks.unlocked("user@example.com", true));
  }

  @Test
  public void localModePrefStaysLockedEvenWithStaleOwnerUntilCleared() {
    // 사용자가 로컬 전용을 고른 표시(prefLocal)가 남아 있으면 잠금을 유지한다.
    assertTrue(LocalModeLocks.locked("user@example.com", true));
    assertTrue(LocalModeLocks.forcedPolicy(2, "user@example.com", true) == 0);
    // Drive 로그인 완료에서 명시적으로 표시를 지우면(prefLocal=false) 열린다.
    assertFalse(LocalModeLocks.locked("user@example.com", false));
    assertTrue(LocalModeLocks.shouldClearLocalMode("user@example.com"));
  }

  @Test
  public void localModeRequiresBothPrefAndMissingOwner() {
    assertTrue(LocalModeLocks.isLocalMode("", true));
    assertFalse(LocalModeLocks.isLocalMode("", false));
    assertFalse(LocalModeLocks.isLocalMode("user@example.com", true));
    assertFalse(LocalModeLocks.isLocalMode(null, false));
  }

  @Test
  public void policyAndBackupStayLockedToNeverDelete() {
    assertEquals(0, LocalModeLocks.forcedPolicy(2, "", true));
    assertEquals(0, LocalModeLocks.forcedPolicy(1, "", false));
    assertEquals(0, LocalModeLocks.forcedPolicy(2, null, false));
    assertEquals(2, LocalModeLocks.forcedPolicy(2, "user@example.com", false));
    assertFalse(LocalModeLocks.canChangePolicy(""));
    assertTrue(LocalModeLocks.canChangePolicy("user@example.com"));
    assertFalse(LocalModeLocks.canEnableBackup(null));
    assertTrue(LocalModeLocks.canEnableBackup("user@example.com"));
    assertTrue(LocalModeLocks.shouldClearLocalMode("user@example.com"));
    assertFalse(LocalModeLocks.shouldClearLocalMode(""));
  }

  @Test
  public void captionCopyIsPoliteAndPlain() {
    assertEquals("Google Drive 연결 시 열림", LocalModeLocks.CAPTION);
    assertEquals("Google Drive를 연결하면 열려요", LocalModeLocks.UNLOCK_MESSAGE);
    assertEquals(3, LocalModeLocks.LOCKED_FEATURES.length);
    for (String s : LocalModeLocks.LOCKED_FEATURES) {
      assertFalse(s.isEmpty());
      assertFalse(s.contains("~"));
    }
  }
}

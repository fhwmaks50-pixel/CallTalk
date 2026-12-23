package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class BackupSkipAutoTest {
  @Test
  public void skipAutoPermanentlyExcludesFromAutoTranscribe() {
    // 정상: 자동 준비 완료 + skipAuto 없음 + (수동이거나 자동 대상 자격 있음)
    assertTrue(Backup.shouldAutoTranscribe(true, false, false, true));
    assertTrue(Backup.shouldAutoTranscribe(true, false, true, false));
    // 3초 미만·환각 의심으로 skipAuto 가 붙으면 24시간 뒤 재확인·수동 백업 트리거에서도 제외.
    assertFalse(Backup.shouldAutoTranscribe(true, true, false, true));
    assertFalse(Backup.shouldAutoTranscribe(true, true, true, true));
    // 자동 엔진이 없거나 대상 자격이 없으면 자동 전사하지 않는다.
    assertFalse(Backup.shouldAutoTranscribe(false, false, false, true));
    assertFalse(Backup.shouldAutoTranscribe(true, false, false, false));
  }

  @Test
  public void deletedCallKeysStayUniqueAndOldestAreTrimmed() {
    Set<String> keys = new LinkedHashSet<>(Arrays.asList("k1", "k2", "k3"));
    // 이미 있는 키를 다시 넣으면 중복 없이 맨 뒤로 올라간다.
    Set<String> moved = Backup.addDeletedKey(keys, "k1", 3);
    assertEquals(Arrays.asList("k2", "k3", "k1"), new ArrayList<>(moved));
    // 상한을 넘으면 가장 오래된 키부터 정리한다.
    Set<String> capped = Backup.addDeletedKey(moved, "k4", 3);
    assertEquals(Arrays.asList("k3", "k1", "k4"), new ArrayList<>(capped));
    // 빈 키는 추가하지 않는다.
    assertEquals(moved, Backup.addDeletedKey(moved, "", 3));
    assertEquals(moved, Backup.addDeletedKey(moved, null, 3));
    // 기존 집합이 null 이어도 안전하다.
    assertEquals(Collections.singleton("k9"), Backup.addDeletedKey(null, "k9", 5000));
  }
}

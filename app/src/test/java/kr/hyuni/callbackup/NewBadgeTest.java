package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class NewBadgeTest {
  @Test
  public void firstRunSetsBaselineToNowAndKeepsExistingOldRecordingsClean() {
    long now = 1_800_000_000_000L;
    // 첫 실행: 저장된 기준이 없으면 지금(now)이 기준이 된다.
    assertTrue(NewBadge.needsBaseline(0L));
    long baseline = NewBadge.initialBaseline(0L, now);
    assertEquals(now, baseline);
    assertFalse(NewBadge.needsBaseline(baseline));

    // 이미 있던 통화(기준보다 오래된 녹음)는 모두 깨끗하다.
    Set<String> seen = Collections.emptySet();
    assertFalse(NewBadge.isNew(now - 60_000, baseline, "old-1", seen));
    assertFalse(NewBadge.isNew(now - 86_400_000L * 30, baseline, "old-2", seen));
    // 기준과 정확히 같은 시각도 New! 가 아니다(동시각 경계).
    assertFalse(NewBadge.isNew(now, baseline, "edge", seen));

    // 두 번째 실행부터는 저장된 기준을 유지한다.
    assertEquals(baseline, NewBadge.initialBaseline(baseline, now + 999_999L));
  }

  @Test
  public void recordingAfterBaselineShowsBadge() {
    long baseline = 1_800_000_000_000L;
    Set<String> seen = Collections.emptySet();
    assertTrue(NewBadge.isNew(baseline + 1, baseline, "file-new", seen));
    assertTrue(NewBadge.isNew(baseline + 60_000, baseline, "  file-new-2  ", seen));
    // 키가 없거나 기준이 없으면 New! 가 아니다.
    assertFalse(NewBadge.isNew(baseline + 60_000, baseline, "", seen));
    assertFalse(NewBadge.isNew(baseline + 60_000, baseline, null, seen));
    assertFalse(NewBadge.isNew(baseline + 60_000, 0L, "file-new", seen));
    // seen 집합이 null 이어도 안전하다.
    assertTrue(NewBadge.isNew(baseline + 60_000, baseline, "file-new", null));
  }

  @Test
  public void openingRoomClearsBadge() {
    long baseline = 1_800_000_000_000L;
    long recorded = baseline + 5_000;
    Set<String> seen = Collections.emptySet();
    assertTrue(NewBadge.isNew(recorded, baseline, "file-new", seen));

    // 대화방을 열면 키가 seen 에 더해지고, 돌아오면 New! 가 사라진다.
    Set<String> after = NewBadge.markSeen(seen, "file-new");
    assertTrue(after.contains("file-new"));
    assertFalse(NewBadge.isNew(recorded, baseline, "file-new", after));
    // 원본 집합은 그대로(순수 함수).
    assertTrue(seen.isEmpty());

    // 공백이 섞인 키도 같은 녹음으로 본다.
    assertFalse(NewBadge.isNew(recorded, baseline, " file-new ", after));
    // 다른 새 녹음은 여전히 New! 이다.
    assertTrue(NewBadge.isNew(baseline + 9_000, baseline, "file-new-2", after));
    // 빈 키는 seen 에 넣지 않는다.
    assertEquals(after, NewBadge.markSeen(after, "  "));
    assertEquals(after, NewBadge.markSeen(after, null));
    assertTrue(NewBadge.isSeen(after, "file-new"));
    assertFalse(NewBadge.isSeen(after, "file-new-2"));
  }

  @Test
  public void markAllReadClearsEveryExistingBadgeAndKeepsFutureOnesWorking() {
    long oldBaseline = 1_800_000_000_000L;
    long now = oldBaseline + 600_000L;
    Set<String> seen = NewBadge.markSeen(Collections.emptySet(), "already-opened");
    // 지금 배지가 떠 있는 녹음들
    assertTrue(NewBadge.isNew(oldBaseline + 10_000, oldBaseline, "new-a", seen));
    assertTrue(NewBadge.isNew(oldBaseline + 20_000, oldBaseline, "new-b", seen));

    long reset = NewBadge.markAllBaseline(oldBaseline, now);
    assertEquals(now, reset);
    Set<String> cleared = NewBadge.clearSeen();
    assertTrue(cleared.isEmpty());

    // 전부 읽음 이후 기존 녹음은 전부 깨끗하다(seen 을 비웠어도 기준 시각이 지금이라 배지 없음).
    assertFalse(NewBadge.isNew(oldBaseline + 10_000, reset, "new-a", cleared));
    assertFalse(NewBadge.isNew(oldBaseline + 20_000, reset, "new-b", cleared));
    assertFalse(NewBadge.isNew(now, reset, "edge", cleared));

    // 기준 시각이 아직 없을 때 눌러도 지금이 기준이 된다.
    assertEquals(now, NewBadge.markAllBaseline(0L, now));
    // 지금보다 뒤에 들어온 새 녹음은 다시 New! 로 보인다.
    assertTrue(NewBadge.isNew(now + 1, reset, "future", cleared));
    assertTrue(NewBadge.isNew(now + 60_000, reset, "future-2", cleared));
  }

  @Test
  public void olderRecordingStaysCleanEvenAfterMarkingOthersSeen() {
    long baseline = 1_800_000_000_000L;
    Set<String> seen = NewBadge.markSeen(Collections.emptySet(), "opened");
    assertFalse(NewBadge.isNew(baseline - 1, baseline, "opened", seen));
    assertFalse(NewBadge.isNew(baseline - 1, baseline, "never-opened-old", seen));
    assertTrue(NewBadge.isNew(baseline + 12_345, baseline, "brand-new", seen));
  }
}

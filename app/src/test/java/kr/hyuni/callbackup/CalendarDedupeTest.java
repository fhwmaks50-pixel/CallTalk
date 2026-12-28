package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class CalendarDedupeTest {
  @Test
  public void similarIgnoresSpacingPunctuationAndContainment() {
    assertTrue(CalendarDedupe.similar("치과 예약", "치과 예약"));
    assertTrue(CalendarDedupe.similar("치과 예약!", "치과"));
    assertTrue(CalendarDedupe.similar("저녁 약속", "저녁약속"));
    assertTrue(CalendarDedupe.similar("병원", "병원 가기"));
    assertFalse(CalendarDedupe.similar("치과", "은행"));
    assertFalse(CalendarDedupe.similar("", "치과"));
    assertFalse(CalendarDedupe.similar("치과", null));
    // 한 글자는 포함 관계로 보지 않는다.
    assertFalse(CalendarDedupe.similar("밥", "밥 먹기"));
    assertTrue(CalendarDedupe.similar("밥", "밥"));
    // 한자·가나 제목도 빈 문자열이 되지 않고 비교된다.
    assertTrue(CalendarDedupe.similar("歯科予約", "歯科 予約"));
    assertFalse(CalendarDedupe.similar("歯科", "銀行"));
  }

  @Test
  public void recordKeyCombinesCallAndIdentity() {
    String key = CalendarDedupe.recordKey("t:abc", "2026-12-30|19:00|저녁약속");
    assertEquals("t:abc#2026-12-30|19:00|저녁약속", key);
    assertEquals("#", CalendarDedupe.recordKey(null, null));
    assertNotEquals(key, CalendarDedupe.recordKey("t:abc", "2026-12-30|20:00|저녁약속"));
    assertNotEquals(key, CalendarDedupe.recordKey("t:xyz", "2026-12-30|19:00|저녁약속"));
  }
}

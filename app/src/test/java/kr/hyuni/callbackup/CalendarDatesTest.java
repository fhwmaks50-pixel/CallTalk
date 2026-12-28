package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.time.LocalDate;
import org.junit.Test;

public class CalendarDatesTest {
  static final LocalDate TUE = LocalDate.of(2026, 12, 29); // 화요일

  @Test
  public void isoDatesStrictly() {
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.parseIso("2026-12-30"));
    assertEquals(LocalDate.of(2027, 1, 5), CalendarDates.parseIso("2027.1.5"));
    assertEquals(LocalDate.of(2027, 1, 5), CalendarDates.parseIso("2027/01/05"));
    assertNull(CalendarDates.parseIso("2026-02-30"));
    assertNull(CalendarDates.parseIso("2026-13-01"));
    assertNull(CalendarDates.parseIso("내일"));
    assertNull(CalendarDates.parseIso(null));
  }

  @Test
  public void todayTomorrowAndDays() {
    assertEquals(TUE, CalendarDates.resolve("오늘", TUE));
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.resolve("내일", TUE));
    assertEquals(LocalDate.of(2026, 12, 31), CalendarDates.resolve("모레", TUE));
    assertEquals(LocalDate.of(2027, 1, 1), CalendarDates.resolve("글피", TUE));
    assertEquals(LocalDate.of(2026, 12, 28), CalendarDates.resolve("어제", TUE));
    assertEquals(LocalDate.of(2026, 12, 27), CalendarDates.resolve("그저께", TUE));
    assertEquals(LocalDate.of(2027, 1, 1), CalendarDates.resolve("3일 후", TUE));
    assertEquals(LocalDate.of(2026, 12, 31), CalendarDates.resolve("2일 뒤", TUE));
    assertEquals(LocalDate.of(2026, 12, 24), CalendarDates.resolve("5일 전", TUE));
    assertEquals(LocalDate.of(2026, 12, 31), CalendarDates.resolve("이틀 뒤", TUE));
    assertEquals(LocalDate.of(2027, 1, 1), CalendarDates.resolve("사흘 후", TUE));
  }

  @Test
  public void weekdaysResolveAgainstAnchorWeek() {
    // 화요일 기준: 이번 주 월요일(12/28)은 이미 지났고, 다음 주 월요일은 2027-01-04.
    assertEquals(LocalDate.of(2027, 1, 4), CalendarDates.resolve("다음 주 월요일", TUE));
    assertEquals(LocalDate.of(2027, 1, 5), CalendarDates.resolve("다음주 화요일", TUE));
    assertEquals(LocalDate.of(2027, 1, 1), CalendarDates.resolve("이번 주 금요일", TUE));
    assertEquals(LocalDate.of(2026, 12, 28), CalendarDates.resolve("이번 주 월요일", TUE));
    assertEquals(LocalDate.of(2027, 1, 11), CalendarDates.resolve("다다음 주 월요일", TUE));
    assertEquals(LocalDate.of(2027, 1, 7), CalendarDates.resolve("담주 목요일", TUE));
    // 주 표시가 없으면 다음으로 오는 그 요일(같은 요일이면 7일 뒤).
    assertEquals(LocalDate.of(2027, 1, 4), CalendarDates.resolve("월요일", TUE));
    assertEquals(LocalDate.of(2027, 1, 5), CalendarDates.resolve("화요일", TUE));
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.resolve("수요일", TUE));
    // 일요일 기준: 내일이 다음 주 월요일.
    LocalDate sun = LocalDate.of(2026, 12, 27);
    assertEquals(LocalDate.of(2026, 12, 28), CalendarDates.resolve("다음 주 월요일", sun));
    assertEquals(LocalDate.of(2026, 12, 21), CalendarDates.resolve("이번 주 월요일", sun));
  }

  @Test
  public void weekendAndMonthDay() {
    assertEquals(LocalDate.of(2027, 1, 2), CalendarDates.resolve("이번 주 주말", TUE));
    assertEquals(LocalDate.of(2027, 1, 2), CalendarDates.resolve("주말", TUE));
    assertEquals(LocalDate.of(2027, 1, 9), CalendarDates.resolve("다음 주 주말", TUE));
    assertEquals(LocalDate.of(2027, 1, 5), CalendarDates.resolve("1월 5일", TUE));
    assertEquals(LocalDate.of(2027, 1, 5), CalendarDates.resolve("1월 5일 화요일", TUE));
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.resolve("12월 30일", TUE));
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.resolve("12/30", TUE));
    // 반년 넘게 지난 날짜는 내년으로 본다.
    assertEquals(LocalDate.of(2027, 3, 2), CalendarDates.resolve("3월 2일", TUE));
    // 아직 지난 지 얼마 안 된 날짜는 그대로 둔다(과거 판정은 CalendarPolicy가 맡는다).
    assertEquals(LocalDate.of(2026, 12, 25), CalendarDates.resolve("12월 25일", TUE));
    assertNull(CalendarDates.resolve("2월 30일", TUE));
  }

  @Test
  public void timeOfDayWordsAndParticlesAreIgnored() {
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.resolve("내일 저녁", TUE));
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.resolve("내일 오후에", TUE));
    assertEquals(LocalDate.of(2027, 1, 4), CalendarDates.resolve("다음 주 월요일에", TUE));
    assertEquals(LocalDate.of(2026, 12, 30), CalendarDates.resolve(" 2026-12-30 ", TUE));
  }

  @Test
  public void ambiguousOrMissingDatesReturnNull() {
    assertNull(CalendarDates.resolve("", TUE));
    assertNull(CalendarDates.resolve(null, TUE));
    assertNull(CalendarDates.resolve("언젠가", TUE));
    assertNull(CalendarDates.resolve("다음에", TUE));
    assertNull(CalendarDates.resolve("나중에", TUE));
    assertNull(CalendarDates.resolve("조만간", TUE));
    assertNull(CalendarDates.resolve("주말쯤", TUE));
    assertNull(CalendarDates.resolve("생일", TUE));
    assertNull(CalendarDates.resolve("내일", null));
  }

  @Test
  public void correctionsAndMultipleDatesAreAmbiguous() {
    assertTrue(CalendarDates.isAmbiguous("언젠가"));
    assertTrue(CalendarDates.isAmbiguous("모레 말고 내일"));
    assertFalse(CalendarDates.isAmbiguous("내일"));
    assertFalse(CalendarDates.isAmbiguous(""));
    assertNull(CalendarDates.resolve("모레 말고 내일", TUE));
    assertNull(CalendarDates.resolve("내일 말고 오늘", TUE));
    assertNull(CalendarDates.resolve("내일이나 모레", TUE));
    // 월·일과 요일이 서로 맞지 않으면 확정하지 않는다(2027-01-05는 화요일).
    assertNull(CalendarDates.resolve("1월 5일 월요일", TUE));
    assertEquals(LocalDate.of(2027, 1, 5), CalendarDates.resolve("1월 5일 화요일", TUE));
  }

  @Test
  public void koreanFormatting() {
    assertEquals("12월 30일 (수)", CalendarDates.formatKorean(LocalDate.of(2026, 12, 30), TUE));
    assertEquals("2027년 1월 4일 (월)", CalendarDates.formatKorean(LocalDate.of(2027, 1, 4), TUE));
    assertEquals("", CalendarDates.formatKorean(null, TUE));
    assertEquals("화", CalendarDates.weekdayName(TUE));
  }
}

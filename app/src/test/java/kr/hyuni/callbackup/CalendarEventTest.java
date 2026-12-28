package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.time.LocalDate;
import org.json.JSONObject;
import org.junit.Test;

public class CalendarEventTest {
  static final LocalDate ANCHOR = LocalDate.of(2026, 12, 29);

  static CalendarEvent event(String title, String date, String time, String conf, boolean store) {
    return new CalendarEvent(title, date, time, 60, "", "", conf, store);
  }

  @Test
  public void clockNormalization() {
    assertEquals("07:00", CalendarEvent.normalizeClock("7:00"));
    assertEquals("19:30", CalendarEvent.normalizeClock("19:30"));
    assertEquals("19:00", CalendarEvent.normalizeClock("19:00:00"));
    assertNull(CalendarEvent.normalizeClock("25:00"));
    assertNull(CalendarEvent.normalizeClock("9:60"));
    assertNull(CalendarEvent.normalizeClock("19:30:99"));
    assertEquals("19:30", CalendarEvent.normalizeClock("19:30:45"));
    assertNull(CalendarEvent.normalizeClock("오후 7시"));
    assertNull(CalendarEvent.normalizeClock(""));
    assertNull(CalendarEvent.normalizeClock("null"));
    assertNull(CalendarEvent.normalizeClock(null));
  }

  @Test
  public void confidenceAndDurationDefaults() {
    assertEquals(CalendarEvent.HIGH, CalendarEvent.normalizeConfidence("HIGH"));
    assertEquals(CalendarEvent.MEDIUM, CalendarEvent.normalizeConfidence(" medium "));
    assertEquals(CalendarEvent.LOW, CalendarEvent.normalizeConfidence("middle"));
    assertEquals(CalendarEvent.LOW, CalendarEvent.normalizeConfidence(null));
    assertEquals(60, CalendarEvent.normalizeDuration(0));
    assertEquals(60, CalendarEvent.normalizeDuration(-5));
    assertEquals(90, CalendarEvent.normalizeDuration(90));
    assertEquals(5, CalendarEvent.normalizeDuration(2));
    assertEquals(720, CalendarEvent.normalizeDuration(9999));
  }

  @Test
  public void fromJsonReadsAllFieldsAndDefaults() throws Exception {
    JSONObject o =
        new JSONObject()
            .put("title", " 치과 예약 ")
            .put("date", "2026-12-30")
            .put("startTime", "14:30")
            .put("durationMin", 40)
            .put("location", "연세치과")
            .put("memo", "보험증 챙기기")
            .put("confidence", "high")
            .put("isStoreReservation", false);
    CalendarEvent e = CalendarEvent.fromJson(o);
    assertNotNull(e);
    assertEquals("치과 예약", e.title);
    assertEquals("2026-12-30", e.date);
    assertEquals("14:30", e.startTime);
    assertEquals(40, e.durationMin);
    assertEquals("연세치과", e.location);
    assertEquals("보험증 챙기기", e.memo);
    assertEquals(CalendarEvent.HIGH, e.confidence);
    assertFalse(e.isStoreReservation);

    JSONObject bare = new JSONObject().put("title", "약속").put("date", "2026-12-30");
    CalendarEvent d = CalendarEvent.fromJson(bare);
    assertNotNull(d);
    assertEquals(60, d.durationMin);
    assertEquals(CalendarEvent.LOW, d.confidence);
    assertNull(d.startTime);
    assertFalse(d.isStoreReservation);

    JSONObject nullTime =
        new JSONObject()
            .put("title", "저녁")
            .put("date", "2026-12-30")
            .put("startTime", JSONObject.NULL)
            .put("confidence", "medium");
    CalendarEvent nt = CalendarEvent.fromJson(nullTime);
    assertNull(nt.startTime);
    assertEquals(CalendarEvent.MEDIUM, nt.confidence);

    // 제목이 비어도 날짜가 있으면 기본 제목.
    CalendarEvent noTitle = CalendarEvent.fromJson(new JSONObject().put("date", "2026-12-30"));
    assertEquals(CalendarEvent.DEFAULT_TITLE, noTitle.title);
    // 제목·날짜가 모두 없으면 '약속 없음'.
    assertNull(CalendarEvent.fromJson(new JSONObject().put("title", "").put("date", "")));
    assertNull(CalendarEvent.fromJson(null));
  }

  @Test
  public void storeFlagMissingOrWrongTypeIsUnknown() throws Exception {
    CalendarEvent missing = CalendarEvent.fromJson(new JSONObject().put("title", "예약").put("date", "2026-12-30"));
    assertFalse(missing.isStoreReservation);
    assertFalse(missing.storeKnown);
    CalendarEvent wrongType =
        CalendarEvent.fromJson(
            new JSONObject().put("title", "예약").put("date", "2026-12-30").put("isStoreReservation", "yes"));
    assertFalse(wrongType.isStoreReservation);
    assertFalse(wrongType.storeKnown);
    CalendarEvent personal =
        CalendarEvent.fromJson(
            new JSONObject().put("title", "예약").put("date", "2026-12-30").put("isStoreReservation", false));
    assertTrue(personal.storeKnown);
    assertFalse(personal.isStoreReservation);
    CalendarEvent store =
        CalendarEvent.fromJson(
            new JSONObject().put("title", "예약").put("date", "2026-12-30").put("isStoreReservation", true));
    assertTrue(store.storeKnown);
    assertTrue(store.isStoreReservation);
    // JSON 왕복에서도 판단 불가 상태가 유지된다.
    CalendarEvent back = CalendarEvent.fromJson(new JSONObject(missing.toJson().toString()));
    assertFalse(back.storeKnown);
  }

  @Test
  public void jsonRoundTrip() throws Exception {
    CalendarEvent e =
        new CalendarEvent("저녁 약속", "2026-12-30", "19:00", 90, "강남역", "조금 늦을 수 있음", "high", false);
    CalendarEvent back = CalendarEvent.fromJson(new JSONObject(e.toJson().toString()));
    assertEquals(e.title, back.title);
    assertEquals(e.date, back.date);
    assertEquals(e.startTime, back.startTime);
    assertEquals(e.durationMin, back.durationMin);
    assertEquals(e.location, back.location);
    assertEquals(e.memo, back.memo);
    assertEquals(e.confidence, back.confidence);
    assertEquals(e.isStoreReservation, back.isStoreReservation);
  }

  @Test
  public void normalizedTitleAndDedupeIdentity() {
    assertEquals("치과예약", CalendarEvent.normalizeTitle("치과 예약!"));
    assertEquals("저녁약속", CalendarEvent.normalizeTitle(" 저녁  약속 "));
    assertEquals(CalendarEvent.normalizeTitle("저녁 약속"), CalendarEvent.normalizeTitle("저녁약속"));
    // 한자·가나 등 다른 문자도 지워지지 않는다.
    assertEquals("歯科予約", CalendarEvent.normalizeTitle("歯科 予約"));
    assertEquals("晚餐約束", CalendarEvent.normalizeTitle("晚餐約束"));
    CalendarEvent a = event("저녁 약속", "2026-12-30", "19:00", "high", false);
    CalendarEvent b = event("저녁약속!", "2026-12-30", "19:00", "medium", false);
    CalendarEvent c = event("저녁 약속", "2026-12-30", "20:00", "high", false);
    CalendarEvent d = event("저녁 약속", "2026-12-31", "19:00", "high", false);
    assertEquals(a.dedupeIdentity(), b.dedupeIdentity());
    assertNotEquals(a.dedupeIdentity(), c.dedupeIdentity());
    assertNotEquals(a.dedupeIdentity(), d.dedupeIdentity());
  }

  @Test
  public void displayLineFormatsDateAndTime() {
    CalendarEvent timed = event("치과 예약", "2026-12-30", "19:00", "high", false);
    assertEquals("12월 30일 (수) 19:00", timed.displayWhen(ANCHOR));
    assertEquals("📅 치과 예약 · 12월 30일 (수) 19:00", timed.displayLine(ANCHOR));
    CalendarEvent allDay = event("치과 예약", "2026-12-30", null, "medium", false);
    assertEquals("12월 30일 (수) 시간 미정", allDay.displayWhen(ANCHOR));
    CalendarEvent noDate = event("약속", "", null, "low", false);
    assertEquals("날짜 미정 시간 미정", noDate.displayWhen(ANCHOR));
    assertEquals("확신도 높음", timed.confidenceLabel());
    assertEquals("확신도 보통", allDay.confidenceLabel());
    assertEquals("확신도 낮음", noDate.confidenceLabel());
    assertTrue(timed.hasDate());
    assertTrue(timed.hasTime());
    assertFalse(noDate.hasDate());
  }
}

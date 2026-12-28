package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.time.*;
import org.junit.Test;

public class CalendarPolicyTest {
  static final LocalDate ANCHOR = LocalDate.of(2026, 12, 29);

  static CalendarEvent e(String date, String time, String conf, boolean store) {
    return new CalendarEvent("치과 예약", date, time, 60, "", "", conf, store);
  }

  @Test
  public void offModeNeverActs() {
    CalendarEvent good = e("2026-12-30", "19:00", CalendarEvent.HIGH, false);
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(good, "off", true, ANCHOR));
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(good, null, true, ANCHOR));
    assertEquals(CalendarPolicy.SKIP_OFF, CalendarPolicy.skipReason(good, "off", true, ANCHOR));
    assertEquals(CalendarPolicy.PLAN_NONE, CalendarPolicy.plan(CalendarPolicy.ACT_NONE, true));
  }

  @Test
  public void storeReservationIsFilteredOnlyWhenToggleIsOn() {
    CalendarEvent store = e("2026-12-30", "19:00", CalendarEvent.HIGH, true);
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(store, "auto", true, ANCHOR));
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(store, "confirm", true, ANCHOR));
    assertEquals(CalendarPolicy.SKIP_STORE, CalendarPolicy.skipReason(store, "auto", true, ANCHOR));
    // 토글을 끄면 개인 약속처럼 다룬다.
    assertEquals(CalendarPolicy.ACT_AUTO, CalendarPolicy.decide(store, "auto", false, ANCHOR));
    assertEquals(CalendarPolicy.ACT_CONFIRM, CalendarPolicy.decide(store, "confirm", false, ANCHOR));
  }

  @Test
  public void missingOrInvalidOrPastDatesAreNeverRegistered() {
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(e("", "19:00", CalendarEvent.HIGH, false), "auto", true, ANCHOR));
    assertEquals(CalendarPolicy.SKIP_NO_DATE, CalendarPolicy.skipReason(e("", "19:00", CalendarEvent.HIGH, false), "auto", true, ANCHOR));
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(e("2026-02-30", "19:00", CalendarEvent.HIGH, false), "confirm", true, ANCHOR));
    assertEquals(CalendarPolicy.SKIP_NO_DATE, CalendarPolicy.skipReason(e("2026-02-30", "19:00", CalendarEvent.HIGH, false), "confirm", true, ANCHOR));
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(e("2026-12-28", "19:00", CalendarEvent.HIGH, false), "auto", true, ANCHOR));
    assertEquals(CalendarPolicy.SKIP_PAST, CalendarPolicy.skipReason(e("2026-12-28", "19:00", CalendarEvent.HIGH, false), "auto", true, ANCHOR));
    // 오늘(기준일) 약속은 등록할 수 있다.
    assertEquals(CalendarPolicy.ACT_AUTO, CalendarPolicy.decide(e("2026-12-29", "21:00", CalendarEvent.HIGH, false), "auto", true, ANCHOR));
  }

  @Test
  public void confidenceFallbackMatrix() {
    // 낮음은 등록하지 않는다.
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(e("2026-12-30", "19:00", CalendarEvent.LOW, false), "auto", true, ANCHOR));
    assertEquals(CalendarPolicy.SKIP_LOW, CalendarPolicy.skipReason(e("2026-12-30", "19:00", CalendarEvent.LOW, false), "confirm", true, ANCHOR));
    // 보통은 자동 등록 대신 확인.
    assertEquals(CalendarPolicy.ACT_CONFIRM, CalendarPolicy.decide(e("2026-12-30", "19:00", CalendarEvent.MEDIUM, false), "auto", true, ANCHOR));
    assertEquals(CalendarPolicy.ACT_CONFIRM, CalendarPolicy.decide(e("2026-12-30", "19:00", CalendarEvent.MEDIUM, false), "confirm", true, ANCHOR));
    // 높음 + 시간 미정 → 확인으로 폴백.
    assertEquals(CalendarPolicy.ACT_CONFIRM, CalendarPolicy.decide(e("2026-12-30", null, CalendarEvent.HIGH, false), "auto", true, ANCHOR));
    // 높음 + 시간 분명 → 자동.
    assertEquals(CalendarPolicy.ACT_AUTO, CalendarPolicy.decide(e("2026-12-30", "19:00", CalendarEvent.HIGH, false), "auto", true, ANCHOR));
    // 확인 후 등록 모드는 높음이어도 항상 확인.
    assertEquals(CalendarPolicy.ACT_CONFIRM, CalendarPolicy.decide(e("2026-12-30", "19:00", CalendarEvent.HIGH, false), "confirm", true, ANCHOR));
  }

  @Test
  public void missingWritePermissionFallsBackSafely() {
    assertEquals(CalendarPolicy.PLAN_AUTO_DIRECT, CalendarPolicy.plan(CalendarPolicy.ACT_AUTO, true));
    assertEquals(CalendarPolicy.PLAN_AUTO_FALLBACK_CONFIRM, CalendarPolicy.plan(CalendarPolicy.ACT_AUTO, false));
    assertTrue(CalendarPolicy.needsConfirmNotice(CalendarPolicy.PLAN_AUTO_FALLBACK_CONFIRM));
    assertFalse(CalendarPolicy.usesInsertIntent(CalendarPolicy.PLAN_AUTO_FALLBACK_CONFIRM));
    assertEquals(CalendarPolicy.PLAN_CONFIRM_DIRECT, CalendarPolicy.plan(CalendarPolicy.ACT_CONFIRM, true));
    assertEquals(CalendarPolicy.PLAN_CONFIRM_INSERT, CalendarPolicy.plan(CalendarPolicy.ACT_CONFIRM, false));
    assertTrue(CalendarPolicy.usesInsertIntent(CalendarPolicy.PLAN_CONFIRM_INSERT));
    assertTrue(CalendarPolicy.needsConfirmNotice(CalendarPolicy.PLAN_CONFIRM_DIRECT));
    assertFalse(CalendarPolicy.usesInsertIntent(CalendarPolicy.PLAN_CONFIRM_DIRECT));
    assertTrue(CalendarPolicy.isAutoPlan(CalendarPolicy.PLAN_AUTO_DIRECT));
    assertFalse(CalendarPolicy.isAutoPlan(CalendarPolicy.PLAN_CONFIRM_DIRECT));
  }

  @Test
  public void unknownStoreFlagNeverAutoRegistersWhileExcludeIsOn() {
    // isStoreReservation 이 없거나 불리언이 아니면 '판단 불가' — 제외 토글이 켜져 있으면 자동 등록하지 않는다.
    CalendarEvent unknown =
        new CalendarEvent("치과 예약", "2026-12-30", "19:00", 60, "", "", CalendarEvent.HIGH, false, false);
    assertFalse(unknown.storeKnown);
    assertEquals(CalendarPolicy.ACT_CONFIRM, CalendarPolicy.decide(unknown, "auto", true, ANCHOR, 0L));
    // 제외 토글을 끄면 개인 약속과 똑같이 다룬다.
    assertEquals(CalendarPolicy.ACT_AUTO, CalendarPolicy.decide(unknown, "auto", false, ANCHOR, 0L));
    // 명시적으로 false(개인 약속)면 자동 등록된다.
    CalendarEvent personal =
        new CalendarEvent("치과 예약", "2026-12-30", "19:00", 60, "", "", CalendarEvent.HIGH, false, true);
    assertEquals(CalendarPolicy.ACT_AUTO, CalendarPolicy.decide(personal, "auto", true, ANCHOR, 0L));
  }

  @Test
  public void alreadyPassedTimeTodayIsOnlyConfirmedNotAuto() {
    CalendarEvent today = e("2026-12-29", "15:00", CalendarEvent.HIGH, false);
    ZoneId z = ZoneId.systemDefault();
    long now = LocalDateTime.of(2026, 12, 29, 20, 0).atZone(z).toInstant().toEpochMilli();
    assertEquals(CalendarPolicy.ACT_CONFIRM, CalendarPolicy.decide(today, "auto", true, ANCHOR, now));
    long morning = LocalDateTime.of(2026, 12, 29, 9, 0).atZone(z).toInstant().toEpochMilli();
    assertEquals(CalendarPolicy.ACT_AUTO, CalendarPolicy.decide(today, "auto", true, ANCHOR, morning));
    // 내일 약속은 현재 시각과 상관없이 자동.
    CalendarEvent tomorrow = e("2026-12-30", "19:00", CalendarEvent.HIGH, false);
    assertEquals(CalendarPolicy.ACT_AUTO, CalendarPolicy.decide(tomorrow, "auto", true, ANCHOR, now));
  }

  @Test
  public void duplicateWindowIsSixtyMinutesOrSameDayForAllDay() {
    ZoneId z = ZoneId.systemDefault();
    long t0 = LocalDateTime.of(2026, 12, 30, 19, 0).atZone(z).toInstant().toEpochMilli();
    long t30 = t0 + 30 * 60_000L;
    long t61 = t0 + 61 * 60_000L;
    assertTrue(CalendarPolicy.looksLikeDuplicate(t0, t0, true));
    assertTrue(CalendarPolicy.looksLikeDuplicate(t30, t0, true));
    assertFalse(CalendarPolicy.looksLikeDuplicate(t61, t0, true));
    long nextDay = t0 + 24L * 60 * 60 * 1000;
    assertFalse(CalendarPolicy.looksLikeDuplicate(nextDay, t0, false));
    assertTrue(CalendarPolicy.looksLikeDuplicate(t30, t0, false));
  }
}

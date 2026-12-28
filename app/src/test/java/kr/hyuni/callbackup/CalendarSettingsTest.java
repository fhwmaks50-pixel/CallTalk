package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class CalendarSettingsTest {
  @Test
  public void defaultsAndNormalizationAreSafeOffFirst() {
    assertEquals(CalendarSettings.MODE_OFF, CalendarSettings.normalizeMode(null));
    assertEquals(CalendarSettings.MODE_OFF, CalendarSettings.normalizeMode(""));
    assertEquals(CalendarSettings.MODE_OFF, CalendarSettings.normalizeMode("weird"));
    assertEquals(CalendarSettings.MODE_OFF, CalendarSettings.normalizeMode("OFF"));
    assertEquals(CalendarSettings.MODE_CONFIRM, CalendarSettings.normalizeMode("confirm"));
    assertEquals(CalendarSettings.MODE_AUTO, CalendarSettings.normalizeMode("auto"));
    assertTrue(CalendarSettings.isOff(null));
    assertTrue(CalendarSettings.isOff("off"));
    assertFalse(CalendarSettings.isOff("confirm"));
    assertFalse(CalendarSettings.isOff("auto"));
  }

  @Test
  public void noCalendarPermissionIsRequestedWhileOff() {
    assertFalse(CalendarSettings.needsPermission(CalendarSettings.MODE_OFF));
    assertFalse(CalendarSettings.needsPermission(null));
    assertTrue(CalendarSettings.needsPermission(CalendarSettings.MODE_CONFIRM));
    assertTrue(CalendarSettings.needsPermission(CalendarSettings.MODE_AUTO));
  }

  @Test
  public void reminderChoicesAndDefaultThirtyMinutes() {
    assertEquals(30, CalendarSettings.REMINDER_DEFAULT);
    assertEquals(30, CalendarSettings.normalizeReminder(30));
    assertEquals(30, CalendarSettings.normalizeReminder(7));
    assertEquals(30, CalendarSettings.normalizeReminder(999));
    assertEquals(-1, CalendarSettings.normalizeReminder(-1));
    assertEquals(10, CalendarSettings.normalizeReminder(10));
    assertEquals(1440, CalendarSettings.normalizeReminder(1440));
    assertEquals("없음", CalendarSettings.reminderLabel(-1));
    assertEquals("10분 전", CalendarSettings.reminderLabel(10));
    assertEquals("30분 전", CalendarSettings.reminderLabel(30));
    assertEquals("1시간 전", CalendarSettings.reminderLabel(60));
    assertEquals("하루 전", CalendarSettings.reminderLabel(1440));
    assertEquals("30분 전", CalendarSettings.reminderLabel(7));
  }

  @Test
  public void labelsAndSummary() {
    assertEquals("끄기", CalendarSettings.modeLabel("off"));
    assertEquals("확인 후 등록", CalendarSettings.modeLabel("confirm"));
    assertEquals("자동 등록", CalendarSettings.modeLabel("auto"));
    assertEquals("꺼짐", CalendarSettings.summary("off", 30, "내 캘린더"));
    assertEquals("확인 후 등록 · 기본 캘린더 · 30분 전", CalendarSettings.summary("confirm", 30, ""));
    assertEquals("자동 등록 · 내 캘린더 · 하루 전", CalendarSettings.summary("auto", 1440, " 내 캘린더 "));
    assertEquals("확인 후 등록 · 기본 캘린더 · 없음", CalendarSettings.summary("confirm", -1, null));
    assertTrue(CalendarSettings.modeDescription("auto").contains("확인 알림"));
    assertTrue(CalendarSettings.modeDescription("off").contains("권한"));
  }

  @Test
  public void permissionStatusText() {
    assertTrue(CalendarSettings.permissionStatus(true, true, "off").contains("꺼져"));
    assertTrue(CalendarSettings.permissionStatus(true, true, "auto").contains("허용됨"));
    assertTrue(CalendarSettings.permissionStatus(true, false, "confirm").contains("읽기만"));
    assertTrue(CalendarSettings.permissionStatus(false, false, "confirm").contains("필요"));
  }
}

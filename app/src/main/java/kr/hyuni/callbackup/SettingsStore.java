package kr.hyuni.callbackup;

import android.content.SharedPreferences;

// 환경 설정 값 읽기·쓰기의 얇은 다리(v1.2.6). 판단 규칙은 CalendarSettings(순수)에 둔다.
final class SettingsStore {
  private SettingsStore() {}

  static String calendarMode(SharedPreferences p) {
    if (p == null) return CalendarSettings.MODE_OFF;
    return CalendarSettings.normalizeMode(p.getString(CalendarSettings.PREF_MODE, CalendarSettings.MODE_OFF));
  }

  static void setCalendarMode(Vault v, String mode) {
    if (v == null || v.p == null) return;
    v.p.edit().putString(CalendarSettings.PREF_MODE, CalendarSettings.normalizeMode(mode)).apply();
  }

  static boolean calendarExcludeStore(SharedPreferences p) {
    return p == null || p.getBoolean(CalendarSettings.PREF_EXCLUDE_STORE, true);
  }

  static void setCalendarExcludeStore(Vault v, boolean on) {
    if (v == null || v.p == null) return;
    v.p.edit().putBoolean(CalendarSettings.PREF_EXCLUDE_STORE, on).apply();
  }

  static int calendarReminderMin(SharedPreferences p) {
    if (p == null) return CalendarSettings.REMINDER_DEFAULT;
    return CalendarSettings.normalizeReminder(
        p.getInt(CalendarSettings.PREF_REMINDER, CalendarSettings.REMINDER_DEFAULT));
  }

  static void setCalendarReminderMin(Vault v, int minutes) {
    if (v == null || v.p == null) return;
    v.p.edit()
        .putInt(CalendarSettings.PREF_REMINDER, CalendarSettings.normalizeReminder(minutes))
        .apply();
  }

  static String calendarId(SharedPreferences p) {
    if (p == null) return "";
    return p.getString(CalendarSettings.PREF_CALENDAR_ID, "");
  }

  static String calendarName(SharedPreferences p) {
    if (p == null) return "";
    return p.getString(CalendarSettings.PREF_CALENDAR_NAME, "");
  }

  static void setCalendarTarget(Vault v, String id, String name) {
    if (v == null || v.p == null) return;
    v.p.edit()
        .putString(CalendarSettings.PREF_CALENDAR_ID, id == null ? "" : id)
        .putString(CalendarSettings.PREF_CALENDAR_NAME, name == null ? "" : name)
        .apply();
  }
}

package kr.hyuni.callbackup;

// 약속 캘린더 연동 설정의 순수 규칙(v1.2.6). Android 의존 없이 단위 테스트로 검증한다.
// - 3단 모드: 끄기(off, 기본) / 확인 후 등록(confirm) / 자동 등록(auto)
// - 가게·손님 예약 통화 제외(기본 ON), 미리 알림 시간(기본 30분 전)
// - 끄기 상태에서는 캘린더 권한을 전혀 요구하지 않는다.
final class CalendarSettings {
  static final String MODE_OFF = "off", MODE_CONFIRM = "confirm", MODE_AUTO = "auto";

  static final String PREF_MODE = "calendarMode";
  static final String PREF_EXCLUDE_STORE = "calendarExcludeStore";
  static final String PREF_CALENDAR_ID = "calendarTargetId";
  static final String PREF_CALENDAR_NAME = "calendarTargetName";
  static final String PREF_REMINDER = "calendarReminderMin";

  // 미리 알림 선택지(분). -1 = 없음.
  static final int REMINDER_NONE = -1;
  static final int REMINDER_DEFAULT = 30;
  static final int[] REMINDER_OPTIONS = {-1, 10, 30, 60, 1440};

  private CalendarSettings() {}

  static String normalizeMode(String mode) {
    if (MODE_CONFIRM.equals(mode)) return MODE_CONFIRM;
    if (MODE_AUTO.equals(mode)) return MODE_AUTO;
    return MODE_OFF;
  }

  static boolean isOff(String mode) {
    return MODE_OFF.equals(normalizeMode(mode));
  }

  // 끄기가 아니면 캘린더 권한이 필요할 수 있다(확인 후 등록의 안전 폴백 포함).
  static boolean needsPermission(String mode) {
    return !isOff(mode);
  }

  static int normalizeReminder(int minutes) {
    for (int m : REMINDER_OPTIONS) if (m == minutes) return m;
    return REMINDER_DEFAULT;
  }

  static String reminderLabel(int minutes) {
    int m = normalizeReminder(minutes);
    if (m == REMINDER_NONE) return "없음";
    if (m == 1440) return "하루 전";
    if (m == 60) return "1시간 전";
    return m + "분 전";
  }

  static String modeLabel(String mode) {
    String m = normalizeMode(mode);
    if (MODE_CONFIRM.equals(m)) return "확인 후 등록";
    if (MODE_AUTO.equals(m)) return "자동 등록";
    return "끄기";
  }

  static String modeDescription(String mode) {
    String m = normalizeMode(mode);
    if (MODE_CONFIRM.equals(m)) return "약속을 찾으면 알림과 앱 카드로 알려 주고, 한 번 누르면 등록해요";
    if (MODE_AUTO.equals(m)) return "날짜·시간이 분명한 약속은 바로 등록하고, 불확실하면 확인 알림으로 바꿔요";
    return "통화에서 약속을 찾지 않아요 · 캘린더 권한도 요청하지 않아요";
  }

  // 설정 줄 오른쪽에 보여 줄 한 줄 요약.
  static String summary(String mode, int reminderMin, String calendarName) {
    String m = normalizeMode(mode);
    if (MODE_OFF.equals(m)) return "꺼짐";
    String cal = calendarName == null || calendarName.trim().isEmpty() ? "기본 캘린더" : calendarName.trim();
    return modeLabel(m) + " · " + cal + " · " + reminderLabel(reminderMin);
  }

  // 설정 섹션 아래 상태 문구.
  static String permissionStatus(boolean canRead, boolean canWrite, String mode) {
    if (isOff(mode)) return "꺼져 있어요 · 켜면 필요할 때만 캘린더 권한을 요청해요";
    if (canRead && canWrite) return "캘린더 읽기·쓰기 권한 허용됨";
    if (canRead) return "읽기만 허용됨 · 등록은 캘린더 앱에서 확인 후 저장돼요";
    return "캘린더 권한이 필요해요 · 허용하면 약속을 찾아 등록해요";
  }
}

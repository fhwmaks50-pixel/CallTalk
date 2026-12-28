package kr.hyuni.callbackup;

import java.time.LocalDate;

// 약속을 등록할지 말지 정하는 순수 판단 규칙(v1.2.6).
// - 끄기: 아무것도 하지 않는다.
// - 가게·손님 예약 통화 제외(기본 ON)면 isStoreReservation 후보는 버린다.
// - 날짜가 없거나 모호하면(해석 실패) high가 될 수 없고 등록·자동 등록하지 않는다.
// - 확신도 낮음(low)은 등록하지 않는다. 보통(medium)은 자동 등록 대신 확인 알림으로 폴백.
// - 자동 등록은 high + 날짜·시간 모두 분명할 때만. 시간이 없으면 확인 알림으로 폴백.
// - WRITE_CALENDAR 권한이 없으면 자동 등록 대신 ACTION_INSERT(캘린더 앱 편집 화면)으로 안전 폴백.
final class CalendarPolicy {
  static final String ACT_NONE = "none", ACT_CONFIRM = "confirm", ACT_AUTO = "auto";
  // 실제 실행 계획
  static final String PLAN_NONE = "none";
  static final String PLAN_CONFIRM_DIRECT = "confirm_direct"; // 알림 → 탭하면 바로 등록
  static final String PLAN_CONFIRM_INSERT = "confirm_insert"; // 알림 → 탭하면 캘린더 앱 편집 화면
  static final String PLAN_AUTO_DIRECT = "auto_direct"; // 바로 등록
  static final String PLAN_AUTO_FALLBACK_CONFIRM = "auto_fallback_confirm"; // 권한 없음 → 확인 알림

  static final String SKIP_OFF = "off";
  static final String SKIP_STORE = "store";
  static final String SKIP_INVALID = "invalid";
  static final String SKIP_NO_DATE = "no_date";
  static final String SKIP_PAST = "past";
  static final String SKIP_LOW = "low";
  static final String SKIP_DUPLICATE = "duplicate";

  static final long DUPLICATE_WINDOW_MS = 60L * 60L * 1000L;

  private CalendarPolicy() {}

  static String skipReason(
      CalendarEvent e, String mode, boolean excludeStore, LocalDate anchor) {
    if (CalendarSettings.isOff(mode)) return SKIP_OFF;
    if (e == null) return SKIP_INVALID;
    if (excludeStore && e.isStoreReservation) return SKIP_STORE;
    LocalDate date = e.parsedDate();
    if (date == null) return SKIP_NO_DATE;
    if (anchor != null && date.isBefore(anchor)) return SKIP_PAST;
    if (CalendarEvent.LOW.equals(e.confidence)) return SKIP_LOW;
    return "";
  }

  // none / confirm / auto
  static String decide(CalendarEvent e, String mode, boolean excludeStore, LocalDate anchor) {
    return decide(e, mode, excludeStore, anchor, 0L);
  }

  // nowMs > 0 이면 실제 현재 시각도 본다(오늘 이미 지나간 시각은 자동 등록하지 않고 확인으로).
  static String decide(CalendarEvent e, String mode, boolean excludeStore, LocalDate anchor, long nowMs) {
    if (!skipReason(e, mode, excludeStore, anchor).isEmpty()) return ACT_NONE;
    String m = CalendarSettings.normalizeMode(mode);
    if (CalendarSettings.MODE_CONFIRM.equals(m)) return ACT_CONFIRM;
    if (!e.isHigh()) return ACT_CONFIRM; // medium → 자동 등록 대신 확인
    // 가게·예약 여부가 응답에 없어 판단하지 못했으면 제외 토글이 켜진 동안은 자동 등록하지 않는다.
    if (excludeStore && !e.storeKnown) return ACT_CONFIRM;
    if (!e.hasTime()) return ACT_CONFIRM; // 시간 불확실 → 확인
    if (nowMs > 0) {
      long start = timedStartMillis(e);
      if (start > 0 && start <= nowMs) return ACT_CONFIRM; // 이미 지난 시각 → 확인
    }
    return ACT_AUTO;
  }

  // 시간이 있는 약속의 절대 시작 시각(ms). 시간대는 기기 기본.
  static long timedStartMillis(CalendarEvent e) {
    if (e == null) return 0;
    LocalDate d = e.parsedDate();
    if (d == null || e.startTime == null) return 0;
    try {
      return d.atTime(java.time.LocalTime.parse(e.startTime))
          .atZone(java.time.ZoneId.systemDefault())
          .toInstant()
          .toEpochMilli();
    } catch (Exception ex) {
      return 0;
    }
  }

  // 권한 상태에 따른 실행 계획. canWrite=false 면 자동 등록 대신 확인/편집 화면으로 폴백.
  static String plan(String decision, boolean canWrite) {
    if (ACT_AUTO.equals(decision)) {
      return canWrite ? PLAN_AUTO_DIRECT : PLAN_AUTO_FALLBACK_CONFIRM;
    }
    if (ACT_CONFIRM.equals(decision)) {
      return canWrite ? PLAN_CONFIRM_DIRECT : PLAN_CONFIRM_INSERT;
    }
    return PLAN_NONE;
  }

  static boolean isAutoPlan(String plan) {
    return PLAN_AUTO_DIRECT.equals(plan);
  }

  static boolean needsConfirmNotice(String plan) {
    return PLAN_CONFIRM_DIRECT.equals(plan)
        || PLAN_CONFIRM_INSERT.equals(plan)
        || PLAN_AUTO_FALLBACK_CONFIRM.equals(plan);
  }

  static boolean usesInsertIntent(String plan) {
    return PLAN_CONFIRM_INSERT.equals(plan);
  }

  // 같은 날짜·시간대(±60분)에 비슷한 제목이 이미 캘린더에 있는지 판단할 때 쓰는 시간 비교.
  static boolean looksLikeDuplicate(long existingStartMs, long newStartMs, boolean hasTime) {
    if (!hasTime) {
      // 시간 미정(종일) 후보는 같은 날 같은 제목이면 중복으로 본다.
      return sameDay(existingStartMs, newStartMs);
    }
    return Math.abs(existingStartMs - newStartMs) <= DUPLICATE_WINDOW_MS;
  }

  static boolean sameDay(long a, long b) {
    java.time.ZoneId z = java.time.ZoneId.systemDefault();
    return java.time.Instant.ofEpochMilli(a).atZone(z).toLocalDate()
        .equals(java.time.Instant.ofEpochMilli(b).atZone(z).toLocalDate());
  }
}

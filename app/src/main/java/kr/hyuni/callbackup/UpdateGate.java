package kr.hyuni.callbackup;

// Pure timing rules for background update checks and the "나중에" cooldown.
final class UpdateGate {
  static final long AUTO_INTERVAL_MS = 15L * 60 * 1000;
  static final long DISMISS_COOLDOWN_MS = 60L * 60 * 1000;
  // 설정의 "업데이트 알림 받기" 스위치(기본 켜짐). SharedPreferences "vault"에 저장한다.
  static final String PREF_NOTIFY = "updateNotify";

  static boolean autoDue(long lastCheckAt, long now) {
    return lastCheckAt <= 0 || now < lastCheckAt || now - lastCheckAt >= AUTO_INTERVAL_MS;
  }

  // 자동 업데이트 알림이 꺼져 있으면 예약된 자동 확인도 하지 않는다.
  // 수동 "업데이트 확인"은 이 규칙을 쓰지 않고 언제든 동작한다.
  static boolean autoAllowed(boolean notifyEnabled, long lastCheckAt, long now) {
    return notifyEnabled && autoDue(lastCheckAt, now);
  }

  static boolean shouldPrompt(
      boolean manual,
      boolean newer,
      String latestVersion,
      String dismissedVersion,
      long dismissedAt,
      long now) {
    if (!newer) return false;
    if (manual) return true;
    if (latestVersion == null || !latestVersion.equals(dismissedVersion) || dismissedAt <= 0)
      return true;
    if (now < dismissedAt) return false;
    return now - dismissedAt >= DISMISS_COOLDOWN_MS;
  }
}

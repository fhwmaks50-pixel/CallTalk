package kr.hyuni.callbackup;

// 자동 백업을 돌릴 조건(네트워크·충전·배터리 하한). 순수 자바라 단위 테스트로 바로 검증한다.
final class BackupPolicy {
  static final String PREF_WIFI = "backupWifiOnly",
      PREF_CHARGE = "backupChargeOnly",
      PREF_BATTERY = "backupMinBattery";
  static final boolean DEFAULT_WIFI = true, DEFAULT_CHARGE = true;
  static final int DEFAULT_BATTERY = 20;
  // 0 means '사용 안 함'. The rest are percents.
  static final int[] BATTERY_CHOICES = {15, 20, 30, 0};

  static final class Settings {
    final boolean wifiOnly, chargeOnly;
    final int minBattery;

    Settings(boolean wifiOnly, boolean chargeOnly, int minBattery) {
      this.wifiOnly = wifiOnly;
      this.chargeOnly = chargeOnly;
      this.minBattery = sanitizeBattery(minBattery);
    }

    boolean allows(boolean wifi, boolean charging, int battery) {
      return reason(wifi, charging, battery).isEmpty();
    }

    // Empty when allowed; otherwise a short Korean reason why auto backup is waiting.
    String reason(boolean wifi, boolean charging, int battery) {
      if (wifiOnly && !wifi) return "Wi-Fi 연결 대기";
      if (chargeOnly && !charging) return "충전 중 대기";
      if (minBattery > 0 && battery >= 0 && battery < minBattery)
        return "배터리 " + minBattery + "% 이상 대기";
      return "";
    }

    String summary() {
      return BackupPolicy.summary(wifiOnly, chargeOnly, minBattery);
    }
  }

  static Settings defaults() {
    return of(DEFAULT_WIFI, DEFAULT_CHARGE, DEFAULT_BATTERY);
  }

  static Settings of(boolean wifiOnly, boolean chargeOnly, int minBattery) {
    return new Settings(wifiOnly, chargeOnly, minBattery);
  }

  static int sanitizeBattery(int b) {
    for (int choice : BATTERY_CHOICES) if (choice == b) return b;
    return DEFAULT_BATTERY;
  }

  static boolean allows(
      boolean wifi,
      boolean charging,
      int battery,
      boolean wifiOnly,
      boolean chargeOnly,
      int minBattery) {
    return of(wifiOnly, chargeOnly, minBattery).allows(wifi, charging, battery);
  }

  static String reason(
      boolean wifi,
      boolean charging,
      int battery,
      boolean wifiOnly,
      boolean chargeOnly,
      int minBattery) {
    return of(wifiOnly, chargeOnly, minBattery).reason(wifi, charging, battery);
  }

  static String networkLabel(boolean wifiOnly) {
    return wifiOnly ? "Wi-Fi에서만" : "모바일 데이터 허용";
  }

  static String chargeLabel(boolean chargeOnly) {
    return chargeOnly ? "충전 중일 때만" : "배터리 사용 중에도";
  }

  static String batteryLabel(int minBattery) {
    int b = sanitizeBattery(minBattery);
    return b <= 0 ? "사용 안 함" : b + "% 이상";
  }

  static String summary(Settings s) {
    return s == null ? defaults().summary() : s.summary();
  }

  static String summary(boolean wifiOnly, boolean chargeOnly, int minBattery) {
    int b = sanitizeBattery(minBattery);
    StringBuilder sb = new StringBuilder();
    sb.append(networkLabel(wifiOnly)).append(" · ").append(chargeLabel(chargeOnly));
    if (b > 0) sb.append(" · 배터리 ").append(b).append("% 이상");
    return sb.toString();
  }
}

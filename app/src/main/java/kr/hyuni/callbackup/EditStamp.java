package kr.hyuni.callbackup;

import android.content.Context;

// 통화(대화)별 편집 버전. 화면이 재생성돼도 유지되도록 SharedPreferences에 저장한다.
// 전사(다시 정리)가 도는 동안 다른 화면에서 편집이 있었는지 비교하는 데 쓴다.
final class EditStamp {
  static final String PREFIX = "editVer:";

  static synchronized long get(Context c, String id) {
    if (c == null || id == null || id.isEmpty()) return 0;
    try {
      return c.getSharedPreferences("vault", 0).getLong(PREFIX + id, 0);
    } catch (Exception e) {
      return 0;
    }
  }

  static synchronized long bump(Context c, String id) {
    if (c == null || id == null || id.isEmpty()) return 0;
    try {
      android.content.SharedPreferences p = c.getSharedPreferences("vault", 0);
      long next = p.getLong(PREFIX + id, 0) + 1;
      p.edit().putLong(PREFIX + id, next).apply();
      return next;
    } catch (Exception e) {
      return 0;
    }
  }
}

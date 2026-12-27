package kr.hyuni.callbackup;

import android.content.*;
import androidx.work.*;
import java.time.LocalDate;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// 기존 미정리 녹음 천천히 정리를 위한 설정·상태·예약(WorkManager) 도우미.
// 실제 전송은 BacklogWorker가 하고, 판단 규칙은 BacklogPolicy(순수 자바)에 모아 둔다.
final class Backlog {
  static final String WORK = "backlogV210", WORK_NOW = "backlogV210_now";
  static final ReentrantLock LOCK = new ReentrantLock();

  static String today() {
    return LocalDate.now().toString();
  }

  static boolean enabled(SharedPreferences p) {
    return p != null && p.getBoolean(BacklogPolicy.PREF_ON, false);
  }

  static int cap(SharedPreferences p) {
    return BacklogPolicy.sanitizeCap(
        p == null ? BacklogPolicy.DEFAULT_CAP : p.getInt(BacklogPolicy.PREF_CAP, BacklogPolicy.DEFAULT_CAP));
  }

  // Drive 백업이 없거나 로컬 전용 표시(prefLocal)가 남아 있으면 잠근다(v2.9 LocalModeLocks와 동일).
  static boolean localOnly(Vault v) {
    return LocalModeLocks.locked(
        v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  static int todayCount(SharedPreferences p, String today) {
    return BacklogPolicy.countForDay(
        p.getString(BacklogPolicy.PREF_DAY, ""), p.getInt(BacklogPolicy.PREF_COUNT, 0), today);
  }

  static String status(Vault v) {
    String today = today();
    return BacklogPolicy.status(
        enabled(v.p),
        localOnly(v),
        todayCount(v.p, today),
        cap(v.p),
        v.p.getString(BacklogPolicy.PREF_STOP, ""),
        v.p.getString(BacklogPolicy.PREF_STOP_DAY, ""),
        today);
  }

  static String stop(Vault v) {
    return v.p.getString(BacklogPolicy.PREF_STOP, "");
  }

  static void setEnabled(Vault v, boolean on) {
    if (on && localOnly(v)) return;
    SharedPreferences.Editor e = v.p.edit().putBoolean(BacklogPolicy.PREF_ON, on);
    // 401 인증 오류는 다시 켜면 풀리지만, 429 한도는 그 날이 지나야 풀린다.
    if (on && BacklogPolicy.STOP_401.equals(stop(v))) clearStop(e);
    e.apply();
    schedule(v);
  }

  static void setCap(Vault v, int choice) {
    v.p.edit().putInt(BacklogPolicy.PREF_CAP, BacklogPolicy.sanitizeCap(choice)).apply();
  }

  // 401 인증 오류 중단은 키를 새로 저장하거나 엔진을 다시 켜거나 이 기능을 다시 켤 때 풀린다.
  static void clearAuthStop(Vault v) {
    if (v == null || v.p == null) return;
    if (!BacklogPolicy.STOP_401.equals(stop(v))) return;
    SharedPreferences.Editor e = v.p.edit();
    clearStop(e);
    e.apply();
    schedule(v);
  }

  // 429 한도 중단은 당일만 유효하므로 다음 날이면 지운다.
  static void clearStale429(Vault v, String today) {
    if (!BacklogPolicy.STOP_429.equals(stop(v))) return;
    String stopDay = v.p.getString(BacklogPolicy.PREF_STOP_DAY, "");
    if (!today.equals(stopDay)) {
      v.p.edit()
          .remove(BacklogPolicy.PREF_STOP)
          .remove(BacklogPolicy.PREF_STOP_DAY)
          .remove(BacklogPolicy.PREF_STOP_AT)
          .apply();
    }
  }

  private static void clearStop(SharedPreferences.Editor e) {
    e.remove(BacklogPolicy.PREF_STOP)
        .remove(BacklogPolicy.PREF_STOP_DAY)
        .remove(BacklogPolicy.PREF_STOP_AT);
  }

  // 실제로 새 대화 정리본을 하나 저장했을 때 오늘 횟수를 하나 올린다.
  static synchronized void markDone(Vault v, String audioId, String today) {
    int count = todayCount(v.p, today);
    SharedPreferences.Editor e =
        v.p.edit().putString(BacklogPolicy.PREF_DAY, today).putInt(BacklogPolicy.PREF_COUNT, count + 1);
    if (audioId != null && !audioId.isEmpty()) e.remove(BacklogPolicy.PREF_SKIP + audioId);
    e.apply();
  }

  static void markStop(Vault v, String kind, String today) {
    if (kind == null || kind.isEmpty()) return;
    v.p.edit()
        .putString(BacklogPolicy.PREF_STOP, kind)
        .putString(BacklogPolicy.PREF_STOP_DAY, today == null ? "" : today)
        .putLong(BacklogPolicy.PREF_STOP_AT, System.currentTimeMillis())
        .apply();
  }

  static boolean skipped(SharedPreferences p, String audioId, long now) {
    if (p == null || audioId == null || audioId.isEmpty()) return false;
    return p.getLong(BacklogPolicy.PREF_SKIP + audioId, 0) > now;
  }

  static void markSkip(Vault v, String audioId, long until) {
    if (audioId == null || audioId.isEmpty()) return;
    v.p.edit().putLong(BacklogPolicy.PREF_SKIP + audioId, until).apply();
  }

  static void schedule(Vault v) {
    if (v == null || v.c == null) return;
    schedule(v.c, v);
  }

  static void schedule(Context c) {
    if (c == null) return;
    schedule(c, new Vault(c));
  }

  // 백업과 같은 조건(와이파이·충전·배터리 하한)으로 15분마다 조용히 돈다.
  static void reschedule(Vault v) { schedule(v.c, v, ExistingWorkPolicy.REPLACE); }

  private static void schedule(Context c, Vault v) {
    schedule(c, v, ExistingWorkPolicy.KEEP);
  }

  private static void schedule(Context c, Vault v, ExistingWorkPolicy nowPolicy) {
    try {
      WorkManager w = WorkManager.getInstance(c);
      if (!enabled(v.p) || localOnly(v) || v.owner().isEmpty()) {
        w.cancelUniqueWork(WORK);
        w.cancelUniqueWork(WORK_NOW);
        return;
      }
      Constraints cs = Backup.constraints(v);
      w.enqueueUniquePeriodicWork(
          WORK,
          ExistingPeriodicWorkPolicy.UPDATE,
          new PeriodicWorkRequest.Builder(BacklogWorker.class, 15, TimeUnit.MINUTES)
              .setConstraints(cs)
              .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
              .build());
      w.enqueueUniqueWork(
          WORK_NOW,
          nowPolicy,
          new OneTimeWorkRequest.Builder(BacklogWorker.class)
              .setConstraints(cs)
              .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
              .build());
    } catch (Exception ignored) {
    }
  }
}

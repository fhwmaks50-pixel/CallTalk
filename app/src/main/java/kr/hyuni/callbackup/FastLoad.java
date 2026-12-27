package kr.hyuni.callbackup;

import android.content.*;
import androidx.work.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// 빠른 로딩(전사 미리 받기) 설정·상태·예약(WorkManager) 도우미.
// 실제 내려받기는 FastLoadWorker가 하고, 판단 규칙은 FastLoadPolicy(순수 자바)에 모아 둔다.
final class FastLoad {
  static final String WORK = "fastLoadV11";
  static final ReentrantLock LOCK = new ReentrantLock();
  static final String PREF_ON = FastLoadPolicy.PREF_ON;
  static final String PREF_WIFI = FastLoadPolicy.PREF_WIFI;
  static final String PREF_STORED = "fastLoadStored";
  static final String PREF_TOTAL = "fastLoadTotal";
  static final String PREF_RUNNING = "fastLoadRunning";
  static final String PREF_DONE_AT = "fastLoadDoneAt";
  // 영구 저장이 불가능한 버전(4MB 초과·체크섬 불일치·사라진 파일)을 매 실행마다 다시 받지 않게 표시.
  static final String PREF_SKIP = "fastLoadSkip";
  // PREF_SKIP(집합)은 순서를 보장하지 않아, 가장 오래된 것부터 버리기 위한 순서를 따로 보관한다.
  static final String PREF_SKIP_ORDER = "fastLoadSkipOrder";
  static final int SKIP_LIMIT = 500;

  private FastLoad() {}

  static boolean enabled(SharedPreferences p) {
    return p != null && p.getBoolean(PREF_ON, false);
  }

  static boolean wifiOnly(SharedPreferences p) {
    return p == null
        ? FastLoadPolicy.WIFI_ONLY_DEFAULT
        : p.getBoolean(PREF_WIFI, FastLoadPolicy.WIFI_ONLY_DEFAULT);
  }

  // Drive 백업이 없거나 로컬 전용 표시(prefLocal)가 남아 있으면 잠근다(v2.9 LocalModeLocks와 동일).
  static boolean localOnly(Vault v) {
    return v == null
        || LocalModeLocks.locked(v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  // 'Wi-Fi에서만' ON이면 UNMETERED, OFF면 CONNECTED. 배터리 부족 상태는 피한다.
  static Constraints constraints(boolean wifiOnly) {
    boolean unmetered = FastLoadPolicy.NET_UNMETERED.equals(FastLoadPolicy.networkConstraint(wifiOnly));
    return new Constraints.Builder()
        .setRequiredNetworkType(unmetered ? NetworkType.UNMETERED : NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build();
  }

  // 토글 ON: 즉시 한 번 예약한다(제약 조건이 바뀔 수 있어 REPLACE).
  // 토글 OFF: 진행 중·예약된 unique work를 즉시 취소한다.
  static void setEnabled(Vault v, boolean on) {
    if (v == null || v.p == null) return;
    if (on && localOnly(v)) return;
    v.p.edit().putBoolean(PREF_ON, on).apply();
    if (!on) {
      cancel(v.c);
      v.p.edit().putBoolean(PREF_RUNNING, false).apply();
      return;
    }
    enqueue(v, ExistingWorkPolicy.REPLACE);
  }

  // 'Wi-Fi에서만' 변경: 제약 조건을 새 값으로 다시 걸어 준다.
  static void setWifiOnly(Vault v, boolean on) {
    if (v == null || v.p == null) return;
    v.p.edit().putBoolean(PREF_WIFI, on).apply();
    if (enabled(v.p)) enqueue(v, ExistingWorkPolicy.REPLACE);
  }

  static void schedule(Vault v) {
    kick(v);
  }

  static void schedule(Context c) {
    if (c == null) return;
    kick(new Vault(c));
  }

  // 목록 동기화 직후 등에 조용히 확인: 이미 예약·진행 중이면 그대로 둔다(KEEP).
  static void kick(Vault v) {
    if (v == null || v.c == null) return;
    if (!enabled(v.p) || localOnly(v) || v.owner().isEmpty()) {
      cancel(v.c);
      return;
    }
    enqueue(v, ExistingWorkPolicy.KEEP);
  }

  // 작업자 자신이 "남은 건이 있다"고 판단했을 때 다음 실행을 뒤에 이어 붙인다.
  static void continueWork(Context c, Vault v) {
    if (c == null || v == null || v.p == null) return;
    if (!enabled(v.p) || localOnly(v) || v.owner().isEmpty()) return;
    try {
      WorkManager.getInstance(c)
          .enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request(v));
    } catch (Exception ignored) {
    }
  }

  static void cancel(Context c) {
    if (c == null) return;
    try {
      WorkManager.getInstance(c).cancelUniqueWork(WORK);
    } catch (Exception ignored) {
    }
  }

  private static OneTimeWorkRequest request(Vault v) {
    return new OneTimeWorkRequest.Builder(FastLoadWorker.class)
        .setConstraints(constraints(wifiOnly(v.p)))
        .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
        .build();
  }

  private static void enqueue(Vault v, ExistingWorkPolicy policy) {
    try {
      if (!enabled(v.p) || localOnly(v) || v.owner().isEmpty()) {
        cancel(v.c);
        return;
      }
      WorkManager.getInstance(v.c).enqueueUniqueWork(WORK, policy, request(v));
    } catch (Exception ignored) {
    }
  }

  // 설정 화면에 보여 줄 현재 캐시 진행 상태(예: "저장됨 120 / 1,035건 · 실행 중").
  static String status(SharedPreferences p) {
    if (p == null) return FastLoadPolicy.progress(0, 0, false, false);
    return FastLoadPolicy.progress(
        p.getInt(PREF_STORED, 0),
        p.getInt(PREF_TOTAL, 0),
        p.getBoolean(PREF_RUNNING, false),
        enabled(p));
  }

  static void markProgress(Vault v, int stored, int total, boolean running) {
    if (v == null || v.p == null) return;
    v.p.edit()
        .putInt(PREF_STORED, Math.max(0, stored))
        .putInt(PREF_TOTAL, Math.max(0, total))
        .putBoolean(PREF_RUNNING, running)
        .apply();
  }

  static void markDone(Vault v, int stored, int total) {
    if (v == null || v.p == null) return;
    v.p.edit()
        .putInt(PREF_STORED, Math.max(0, stored))
        .putInt(PREF_TOTAL, Math.max(0, total))
        .putBoolean(PREF_RUNNING, false)
        .putLong(PREF_DONE_AT, System.currentTimeMillis())
        .apply();
  }

  static Set<String> skipVersions(SharedPreferences p) {
    if (p == null) return Collections.emptySet();
    Set<String> skip = p.getStringSet(PREF_SKIP, Collections.emptySet());
    return skip == null ? Collections.emptySet() : skip;
  }

  static boolean skipped(SharedPreferences p, String version) {
    if (p == null || version == null || version.isEmpty()) return false;
    return skipVersions(p).contains(version);
  }

  static void markSkip(Vault v, String version) {
    if (v == null || v.p == null) return;
    markSkip(v.p, version);
  }

  // 상한(SKIP_LIMIT)을 넘으면 전체를 비우지 않고 가장 오래된 항목부터 버린다.
  static void markSkip(SharedPreferences p, String version) {
    if (p == null || version == null || version.isEmpty()) return;
    List<String> order = FastLoadPolicy.splitSkip(p.getString(PREF_SKIP_ORDER, ""));
    // 순서 정보가 없던 예전 저장값도 잃지 않게 뒤에 붙인다.
    for (String old : skipVersions(p)) if (old != null && !order.contains(old)) order.add(old);
    order = FastLoadPolicy.pushSkip(order, version, SKIP_LIMIT);
    p.edit()
        .putStringSet(PREF_SKIP, new LinkedHashSet<>(order))
        .putString(PREF_SKIP_ORDER, FastLoadPolicy.joinSkip(order))
        .apply();
  }

  // 전사 미리보기 저장 경로. 빠른 로딩 ON이면 영구 저장소(filesDir/transcripts),
  // OFF면 기존 cacheDir/preview-<version> 방식 그대로.
  static void writePreview(Context c, SharedPreferences p, String version, byte[] bytes) {
    if (c == null || version == null || bytes == null) return;
    if (enabled(p)) TranscriptStore.save(c.getFilesDir(), version, bytes);
    else TranscriptStore.saveLegacy(c.getCacheDir(), version, bytes);
  }

  static void writePreview(Context c, Vault v, String version, byte[] bytes) {
    if (c == null) return;
    writePreview(c, v != null ? v.p : new Vault(c).p, version, bytes);
  }

  // 새 전사 버전을 저장하고, 알고 있던 이전 버전 미리보기는 저장에 성공하면 바로 지운다(구버전 누적 방지).
  static boolean replacePreview(
      Context c, SharedPreferences p, String oldVersion, String version, byte[] bytes) {
    if (c == null || version == null || bytes == null) return false;
    boolean ok =
        enabled(p)
            ? TranscriptStore.save(c.getFilesDir(), version, bytes)
            : TranscriptStore.saveLegacy(c.getCacheDir(), version, bytes);
    if (ok && oldVersion != null && !oldVersion.isEmpty() && !oldVersion.equals(version)) {
      TranscriptStore.delete(c.getFilesDir(), c.getCacheDir(), oldVersion);
    }
    return ok;
  }

  static boolean replacePreview(
      Context c, Vault v, String oldVersion, String version, byte[] bytes) {
    if (c == null) return false;
    return replacePreview(c, v != null ? v.p : new Vault(c).p, oldVersion, version, bytes);
  }

  static boolean networkAllowed(Vault v) {
    return v != null && !localOnly(v)
        && FastLoadPolicy.allowNetwork(v.online(), wifiOnly(v.p), v.onWifi());
  }
}

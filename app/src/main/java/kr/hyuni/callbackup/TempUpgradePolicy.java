package kr.hyuni.callbackup;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 비상 폴백(whisper.cpp 등 로컬)으로 만든 임시 대화는 클라우드 API가 정상이면 나중에
// 화자 분리된 고품질 버전으로 조용히 다시 정리할 후보다. 다만 사용자가 직접 편집한 통화와
// 사용자가 온디바이스를 1순위로 고정한 경우에는 절대 덮어쓰지 않는다.
// 핵심 판단은 순수 자바라 단위 테스트로 검증한다.
final class TempUpgradePolicy {
  static final String PREF_TEMP = "localTempIds";
  static final String PREF_EDITED = "localTempEditedIds";
  static final String WHISPER = EngineSettings.WHISPER;
  // 읽기-수정-저장 전체를 한 잠금으로 묶어 동시에 도는 작업이 서로의 변경을 잃지 않게 한다.
  private static final Object LOCK = new Object();

  // localTemp: 로컬 폴백으로 만든 임시 전사 / userEdited: 사용자가 손댄 적 있음 /
  // devicePinnedFirst: 우선순위 1순위가 온디바이스 whisper / cloudReady: 클라우드 API 사용 가능.
  static boolean shouldUpgrade(
      boolean localTemp, boolean userEdited, boolean devicePinnedFirst, boolean cloudReady) {
    return localTemp && !userEdited && !devicePinnedFirst && cloudReady;
  }

  // 우선순위 목록의 첫 엔진이 whisper(모델 준비 상태)면 사용자가 온디바이스를 1순위로 고정한 것.
  static boolean devicePinnedFirst(String priorityCsv, boolean whisperReady) {
    List<String> order = EngineSettings.parsePriority(priorityCsv, whisperReady);
    if (order.isEmpty()) return false;
    return WHISPER.equals(order.get(0));
  }

  static String markKey(String id) {
    return id == null ? "" : id.trim();
  }

  // 후보 id 중 지금 업그레이드해도 되는 것만 순서대로 고른다.
  static List<String> candidates(
      List<String> ids,
      Set<String> localTemp,
      Set<String> edited,
      boolean devicePinnedFirst,
      boolean cloudReady) {
    List<String> out = new ArrayList<>();
    if (ids == null) return out;
    for (String id : ids) {
      if (id == null || id.isEmpty()) continue;
      boolean temp = localTemp != null && localTemp.contains(id);
      boolean touched = edited != null && edited.contains(id);
      if (shouldUpgrade(temp, touched, devicePinnedFirst, cloudReady)) out.add(id);
    }
    return out;
  }

  // ── SharedPreferences 보관 (앱 내부 표시) ──

  static void mark(SharedPreferences p, String id) {
    add(p, PREF_TEMP, markKey(id));
  }

  static void clear(SharedPreferences p, String id) {
    remove(p, PREF_TEMP, markKey(id));
  }

  static boolean isTemp(SharedPreferences p, String id) {
    return has(p, PREF_TEMP, markKey(id));
  }

  // 사용자가 직접 편집하면 임시 표시는 '편집됨'으로 남아 자동 덮어쓰기 대상에서 빠진다.
  static void markEdited(SharedPreferences p, String id) {
    add(p, PREF_EDITED, markKey(id));
  }

  static boolean isEdited(SharedPreferences p, String id) {
    return has(p, PREF_EDITED, markKey(id));
  }

  static void forget(SharedPreferences p, String id) {
    String k = markKey(id);
    synchronized (LOCK) {
      remove(p, PREF_TEMP, k);
      remove(p, PREF_EDITED, k);
    }
  }

  private static void add(SharedPreferences p, String pref, String id) {
    if (p == null || id.isEmpty()) return;
    synchronized (LOCK) {
      Set<String> set = new HashSet<>(p.getStringSet(pref, Collections.emptySet()));
      if (set.add(id)) p.edit().putStringSet(pref, set).apply();
    }
  }

  private static void remove(SharedPreferences p, String pref, String id) {
    if (p == null || id.isEmpty()) return;
    synchronized (LOCK) {
      Set<String> set = new HashSet<>(p.getStringSet(pref, Collections.emptySet()));
      if (set.remove(id)) p.edit().putStringSet(pref, set).apply();
    }
  }

  private static boolean has(SharedPreferences p, String pref, String id) {
    if (p == null || id.isEmpty()) return false;
    synchronized (LOCK) {
      return p.getStringSet(pref, Collections.emptySet()).contains(id);
    }
  }
}

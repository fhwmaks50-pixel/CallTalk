package kr.hyuni.callbackup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

// 빠른 로딩(전사 미리 받기)의 순수 규칙 — 설정 키 기본값, 네트워크 제약 이름, 후보 고르기, 진행 문구.
final class FastLoadPolicy {
  static final String PREF_ON = "fastLoad";
  static final String PREF_WIFI = "fastLoadWifiOnly";
  static final boolean WIFI_ONLY_DEFAULT = true;
  // 한 번 실행할 때 내려받는 상한(대용량·오래 붙잡힘 방지). 남은 건은 다음 실행이 이어받는다.
  static final int MAX_PER_RUN = 100;
  static final long MAX_BYTES = TranscriptStore.MAX_BYTES;
  static final String NET_UNMETERED = "UNMETERED";
  static final String NET_CONNECTED = "CONNECTED";

  private FastLoadPolicy() {}

  // WorkManager 제약: 'Wi-Fi에서만' ON이면 UNMETERED, OFF면 CONNECTED(+ 배터리 부족 아님).
  static String networkConstraint(boolean wifiOnly) {
    return wifiOnly ? NET_UNMETERED : NET_CONNECTED;
  }

  // 빠른 로딩 대상이 되는 전사 항목(로컬 전용 항목·현장 녹음·버전 없는 항목 제외), 최신순.
  static List<InboxCache.Item> eligible(
      List<InboxCache.Item> items, Set<String> recordedNames) {
    List<InboxCache.Item> out = new ArrayList<>();
    if (items == null) return out;
    for (InboxCache.Item it : items) {
      if (it == null || it.id == null || it.id.isEmpty()) continue;
      if (LocalStore.isLocal(it.id)) continue;
      if (!TranscriptStore.validVersion(it.version)) continue;
      if (Recordings.isRecordedEntry(it.name, recordedNames)) continue;
      out.add(it);
    }
    out.sort(Comparator.comparingLong((InboxCache.Item it) -> it.date).reversed());
    return out;
  }

  // 아직 영구 저장소(stored)에 없는 버전만 최신순으로 고른다. 같은 버전은 한 번만.
  static List<InboxCache.Item> pending(
      List<InboxCache.Item> items, Set<String> stored, Set<String> recordedNames) {
    return pending(items, stored, recordedNames, Collections.emptySet());
  }

  // 영구 저장소에도 없고 건너뛴 버전(skipped: 4MB 초과·체크섬 불일치·사라진 파일)에도 없는 것만 고른다.
  // 건너뛴 버전을 빼야 진행률 total 이 영원히 남지 않고 완료 상태로 수렴한다.
  static List<InboxCache.Item> pending(
      List<InboxCache.Item> items,
      Set<String> stored,
      Set<String> recordedNames,
      Set<String> skipped) {
    List<InboxCache.Item> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (InboxCache.Item it : eligible(items, recordedNames)) {
      if (stored != null && stored.contains(it.version)) continue;
      if (skipped != null && skipped.contains(it.version)) continue;
      if (!seen.add(it.version)) continue;
      out.add(it);
    }
    return out;
  }

  // 목록 캐시 항목들이 가리키는 전사 버전 집합(GC 에서 남길 버전).
  static Set<String> versionsOf(List<InboxCache.Item> items) {
    Set<String> out = new HashSet<>();
    if (items == null) return out;
    for (InboxCache.Item it : items) {
      if (it != null && TranscriptStore.validVersion(it.version)) out.add(it.version);
    }
    return out;
  }

  // 이번 실행이 끝난 뒤 진행 표시에 남길 전체 건수(중간에 건너뛴 항목은 빼고, 저장된 건 아래로는 내리지 않는다).
  static int totalAfterRun(int total, int skipped, int stored) {
    int t = Math.max(0, total) - Math.max(0, skipped);
    return Math.max(Math.max(0, stored), t);
  }

  // 목록에서 영구 저장소에 이미 들어간 대상 수(진행 표시의 '저장됨'). 같은 버전은 한 번만 센다.
  static int storedCount(
      List<InboxCache.Item> items, Set<String> stored, Set<String> recordedNames) {
    if (stored == null || stored.isEmpty()) return 0;
    int n = 0;
    Set<String> counted = new HashSet<>();
    for (InboxCache.Item it : eligible(items, recordedNames))
      if (stored.contains(it.version) && counted.add(it.version)) n++;
    return n;
  }

  // 이번 실행에서 내려받을 최대 건수.
  static int takeCount(int pendingCount) {
    if (pendingCount <= 0) return 0;
    return Math.min(pendingCount, MAX_PER_RUN);
  }

  // 실행 뒤에도 아직 남은(저장 안 됐고 건너뛰지도 않은) 건이 있는지.
  static boolean hasMore(int pendingCount, int skipped, int done) {
    return pendingCount - skipped > done;
  }

  // 건너뛴 버전 목록(가장 오래된 것 → 최신)에 하나를 더한다. 상한을 넘으면 가장 오래된 것부터 버린다.
  // 예전에는 상한을 넘을 때 전체를 비워 같은 파일을 무한히 다시 받았기 때문에 순서를 지켜 꼬리만 남긴다.
  static List<String> pushSkip(List<String> order, String version, int limit) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    if (order != null) {
      for (String v : order) if (v != null && !v.isEmpty()) out.add(v);
    }
    if (version != null && !version.isEmpty()) {
      out.remove(version);
      out.add(version);
    }
    int max = Math.max(1, limit);
    List<String> list = new ArrayList<>(out);
    while (list.size() > max) list.remove(0);
    return list;
  }

  static String joinSkip(List<String> order) {
    if (order == null || order.isEmpty()) return "";
    StringBuilder sb = new StringBuilder();
    for (String v : order) {
      if (v == null || v.isEmpty()) continue;
      if (sb.length() > 0) sb.append('\n');
      sb.append(v);
    }
    return sb.toString();
  }

  static List<String> splitSkip(String raw) {
    List<String> out = new ArrayList<>();
    if (raw == null || raw.isEmpty()) return out;
    for (String part : raw.split("\\n")) {
      String v = part.trim();
      if (!v.isEmpty() && !out.contains(v)) out.add(v);
    }
    return out;
  }

  // 다운로드 중 예외가 났을 때 건너뛰기(PREF_SKIP)로 보내지 말고 루프를 멈춰야 하는지.
  // - 작업이 이미 비활성(토글 OFF·로그아웃·정지)이면 멈춘다.
  // - OkHttp 가 취소할 때 내는 "Canceled" 같은 취소 예외도 건너뛰기로 남기지 않고 멈춘다.
  static boolean shouldAbortDownload(boolean stillActive, String message) {
    if (!stillActive) return true;
    if (message == null) return false;
    String m = message.trim();
    return "canceled".equalsIgnoreCase(m) || "cancelled".equalsIgnoreCase(m);
  }

  // 설정 화면에 보여 줄 한 줄 상태. 예) "저장됨 120 / 1,035건 · 실행 중" / "대기 중" / "완료".
  static String progress(int stored, int total, boolean running, boolean enabled) {
    if (!enabled) return "꺼짐";
    int s = Math.max(0, stored), t = Math.max(0, total);
    if (t == 0 && s == 0) return "대기 중";
    String counts = String.format(Locale.KOREA, "%,d / %,d건", s, t);
    if (running) return "저장됨 " + counts + " · 실행 중";
    if (t > 0 && s >= t) return "저장됨 " + counts + " · 완료";
    return "저장됨 " + counts + " · 대기 중";
  }

  static boolean allowNetwork(boolean online, boolean wifiOnly, boolean wifi) {
    return online && (!wifiOnly || wifi);
  }

  static boolean authError(String msg) {
    return "login".equals(msg) || "authEmpty".equals(msg)
        || (msg != null && (msg.startsWith("HTTP 401") || msg.startsWith("HTTP 403")));
  }

  static boolean complete(int stored, int total, boolean retry) {
    return !retry && stored >= total;
  }
}

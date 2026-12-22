package kr.hyuni.callbackup;

import java.util.*;

// 인박스 목록의 'New!' 알약 배지 규칙(순수 자바).
// - v2.13 으로 올린 뒤 처음 실행할 때는 아직 기준 시각(baseline)이 없으므로 '지금'을 기준으로 저장한다.
//   그래야 예전 통화 11,000여 건이 한꺼번에 New! 로 뜨지 않는다.
// - 녹음 시각(date)이 기준 시각보다 '뒤'이고, 아직 대화방에서 열지 않은(seen 아님) 녹음만 New! 로 보여 준다.
// - 대화방을 열면 그 녹음 키를 seen 에 더해 New! 가 바로 사라진다.
final class NewBadge {
  static final String PREF_BASELINE = "newBadgeBaseline";
  static final String PREF_SEEN = "newBadgeSeen";

  private NewBadge() {}

  // 기준 시각이 아직 없으면(<=0) 지금(now)을 첫 기준으로 삼는다. 이미 있으면 그대로 둔다.
  static long initialBaseline(long storedBaseline, long now) {
    return storedBaseline > 0 ? storedBaseline : now;
  }

  // 기준 시각을 새로 저장해야 하는지(처음 실행일 때만 true).
  static boolean needsBaseline(long storedBaseline) {
    return storedBaseline <= 0;
  }

  // 녹음 키(대화방이 받는 Drive 텍스트 파일 id)를 다듬는다.
  static String key(String id) {
    return id == null ? "" : id.trim();
  }

  static boolean isNew(long recordedAt, long baseline, String id, Set<String> seen) {
    String k = key(id);
    if (k.isEmpty() || baseline <= 0) return false;
    if (recordedAt <= baseline) return false;
    return seen == null || !seen.contains(k);
  }

  // 열어 본 녹음 키를 더한 새 집합을 돌려준다(원본 집합은 바꾸지 않는다).
  static Set<String> markSeen(Set<String> seen, String id) {
    Set<String> next = new HashSet<>();
    if (seen != null) next.addAll(seen);
    String k = key(id);
    if (!k.isEmpty()) next.add(k);
    return next;
  }

  static boolean isSeen(Set<String> seen, String id) {
    String k = key(id);
    return !k.isEmpty() && seen != null && seen.contains(k);
  }

  // 설정의 '전부 읽음': 기준 시각을 지금(now)으로 올린다. 이 시각 이후의 새 녹음만 다음에 New! 가 된다.
  static long markAllBaseline(long storedBaseline, long now) {
    return now > 0 ? now : storedBaseline;
  }

  // 전부 읽음 때 비우는 seen 집합(원본을 바꾸지 않는 순수 함수).
  static Set<String> clearSeen() {
    return new HashSet<>();
  }
}

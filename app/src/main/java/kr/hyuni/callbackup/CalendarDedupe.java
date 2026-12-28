package kr.hyuni.callbackup;

// 같은 약속을 두 번 등록하지 않기 위한 제목 유사도 규칙(v1.2.6). 순수 자바.
final class CalendarDedupe {
  private CalendarDedupe() {}

  // 공백·문장부호·대소문자를 무시하고 비교한다. 짧은 쪽이 2글자 이상이면 포함 관계도 같은 약속으로 본다.
  // 예) "치과 예약" ↔ "치과" → 같음, "병원" ↔ "은행" → 다름.
  static boolean similar(String a, String b) {
    String x = CalendarEvent.normalizeTitle(a), y = CalendarEvent.normalizeTitle(b);
    if (x.isEmpty() || y.isEmpty()) return false;
    if (x.equals(y)) return true;
    if (Math.min(x.length(), y.length()) < 2) return false;
    return x.contains(y) || y.contains(x);
  }

  // 로컬 중복 방지 기록 키: 통화 파일 키 + (날짜|시각|정규화 제목).
  static String recordKey(String callKey, String dedupeIdentity) {
    return (callKey == null ? "" : callKey) + "#" + (dedupeIdentity == null ? "" : dedupeIdentity);
  }
}

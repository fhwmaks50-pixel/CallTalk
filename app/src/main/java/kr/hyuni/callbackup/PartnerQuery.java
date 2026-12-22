package kr.hyuni.callbackup;

import java.util.Locale;

// `@이름 검색내용` 검색 문법. 맨 앞의 @토큰을 상대 이름 필터로, 나머지를 검색어로 나눈다.
// 예) "@민수 병원" -> partner "민수", term "병원" / "@민수❤️" -> partner "민수❤️", term ""
final class PartnerQuery {
  final String partner, term;

  PartnerQuery(String partner, String term) {
    this.partner = partner == null ? "" : partner;
    this.term = term == null ? "" : term;
  }

  boolean hasPartner() {
    return !partner.isEmpty();
  }

  boolean hasTerm() {
    return !term.isEmpty();
  }

  static PartnerQuery parse(String input) {
    String s = input == null ? "" : input.trim();
    if (!s.startsWith("@")) return new PartnerQuery("", s);
    int i = 1;
    while (i < s.length() && !Character.isWhitespace(s.charAt(i))) i++;
    String name = Transcript.stripCallPrefix(s.substring(1, i)).trim();
    String rest = s.substring(i).trim();
    if (name.isEmpty()) return new PartnerQuery("", rest);
    return new PartnerQuery(name, rest);
  }

  // 상대 이름이 통화 제목이나 원본 파일명에 포함되는지(대소문자 무시 부분 일치).
  static boolean matches(String partner, String title, String rawName) {
    String t = partner == null ? "" : partner.trim().toLowerCase(Locale.ROOT);
    if (t.isEmpty()) return true;
    String titleL = title == null ? "" : Transcript.stripCallPrefix(title).toLowerCase(Locale.ROOT);
    String rawL = rawName == null ? "" : rawName.toLowerCase(Locale.ROOT);
    return titleL.contains(t) || rawL.contains(t);
  }

  static String chipText(String partner, int count) {
    return "@" + (partner == null ? "" : partner) + " · " + count + "건  ·  전체 보기 ✕";
  }
}

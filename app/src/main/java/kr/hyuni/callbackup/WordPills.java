package kr.hyuni.callbackup;

import java.util.*;

// '자주 쓰는 단어' 알약(칩) 보드의 순수 자바 규칙.
// 저장 형식은 예전과 똑같은 쉼표 구분 문자열(VocabDict.PREF)이라 기존 사용자 단어가 그대로 남는다.
// - 단어 안의 띄어쓰기는 그대로 둔다("김 대표님", "샘플 소갈비"). 띄어쓰기로는 절대 나누지 않는다.
// - 쉼표(반각·전각)와 줄바꿈만 구분자로 써서 "직원A, 홍길동"처럼 붙여넣어도 여러 개가 한 번에 들어간다.
// - 앞뒤 공백·빈 칸·중복(영문 대소문자 무시)·길이/개수 제한은 VocabDict와 같은 규칙을 쓴다.
final class WordPills {
  private WordPills() {}

  // 저장된 쉼표 구분 문자열 -> 단어 목록.
  static List<String> parse(String raw) {
    return VocabDict.parse(raw);
  }

  // 100% 기존 저장 형식(쉼표 + 공백)으로 되돌린다. 빈 목록이면 빈 문자열.
  static String format(List<String> words) {
    return VocabDict.join(words);
  }

  // 입력칸 문자열을 단어 조각으로 나눈다. 쉼표/줄바꿈만 구분자이고 단어 안의 띄어쓰기는 남긴다.
  static List<String> splitInput(String input) {
    if (input == null) return new ArrayList<>();
    return VocabDict.parse(input);
  }

  // 현재 목록에 입력(한 개 또는 쉼표로 이어 붙인 여러 개)을 더한 새 목록을 돌려준다.
  // 원본 목록은 바꾸지 않는다. 빈 입력·중복은 건너뛰고, MAX_WORDS/MAX_LEN 제한은 VocabDict 규칙을 따른다.
  static List<String> add(List<String> current, String input) {
    List<String> next = new ArrayList<>();
    if (current != null) next.addAll(VocabDict.parse(format(current)));
    if (input == null) return next;
    for (String word : splitInput(input)) {
      if (next.size() >= VocabDict.MAX_WORDS) break;
      if (!contains(next, word)) next.add(word);
    }
    return next;
  }

  // 중복 판정: 앞뒤 공백을 걷어 낸 뒤 영문은 대소문자 무시(저장 규칙과 동일).
  static boolean contains(List<String> words, String word) {
    if (words == null || word == null) return false;
    String key = word.trim().toLowerCase(Locale.ROOT);
    if (key.isEmpty()) return false;
    for (String w : words) {
      if (w != null && w.toLowerCase(Locale.ROOT).equals(key)) return true;
    }
    return false;
  }

  // index 번째 알약을 뺀 새 목록. 범위 밖이면 그대로 복사한 목록을 돌려준다.
  static List<String> remove(List<String> current, int index) {
    List<String> next = new ArrayList<>();
    if (current == null) return next;
    next.addAll(current);
    if (index >= 0 && index < next.size()) next.remove(index);
    return next;
  }

  // 알약 폭(widths)을 maxWidth 안에 왼쪽->오른쪽으로 채우고, 넘치면 다음 줄로 넘긴다.
  // 돌려주는 행 목록의 0번째가 1층(가장 아래·입력칸 바로 위), 1번째가 그 위 2층이다.
  // 같은 행의 알약 사이에는 gap이 들어간다.
  static List<List<Integer>> packRows(int[] widths, int gap, int maxWidth) {
    List<List<Integer>> rows = new ArrayList<>();
    if (widths == null || widths.length == 0) return rows;
    int limit = Math.max(0, maxWidth);
    int spacing = Math.max(0, gap);
    List<Integer> row = new ArrayList<>();
    int used = 0;
    for (int i = 0; i < widths.length; i++) {
      int w = Math.max(0, widths[i]);
      if (!row.isEmpty() && used + spacing + w > limit) {
        rows.add(row);
        row = new ArrayList<>();
        used = 0;
      }
      used += (row.isEmpty() ? 0 : spacing) + w;
      row.add(i);
    }
    if (!row.isEmpty()) rows.add(row);
    return rows;
  }
}

package kr.hyuni.callbackup;

import java.util.*;

// 사용자가 직접 등록한 '자주 쓰는 단어' 사전. 쉼표로 구분한 입력을 다듬어 저장하고,
// 대화 정리·교정 AI 호출에 상대 이름과 함께 참고 힌트로 붙인다. 기본 내장 단어는 없다.
final class VocabDict {
  static final String PREF = "vocabWords";
  static final int MAX_WORDS = 200, MAX_LEN = 40;

  // Splits on commas (ASCII or full-width) and line breaks, trims, drops empties and dedupes
  // case-insensitively while keeping the first spelling and order.
  static List<String> parse(String csv) {
    LinkedHashMap<String, String> seen = new LinkedHashMap<>();
    if (csv == null) return new ArrayList<>();
    for (String piece : csv.split("[,，\\n\\r]+")) {
      String w = piece.replace("\ufeff", "").trim().replaceAll("\\s+", " ");
      if (w.isEmpty()) continue;
      if (w.length() > MAX_LEN) w = w.substring(0, MAX_LEN).trim();
      if (w.isEmpty()) continue;
      String key = w.toLowerCase(Locale.ROOT);
      if (!seen.containsKey(key)) seen.put(key, w);
      if (seen.size() >= MAX_WORDS) break;
    }
    return new ArrayList<>(seen.values());
  }

  static String join(List<String> words) {
    if (words == null) return "";
    return String.join(", ", parse(String.join(",", words)));
  }

  // 정리된 저장용 문자열.
  static String clean(String csv) {
    return join(parse(csv));
  }

  // 파일명에서 뽑은 상대 이름과 자주 쓰는 단어를 AI 참고 힌트 문장으로 만든다.
  // 둘 다 비어 있으면 빈 문자열을 돌려준다.
  static String hint(String csv, String partner) {
    List<String> words = parse(csv);
    String name = Transcript.stripCallPrefix(partner == null ? "" : partner).trim();
    if (name.startsWith("알 수 없는")) name = "";
    StringBuilder sb = new StringBuilder();
    if (!name.isEmpty()) {
      sb.append("- 이 통화의 상대방 이름은 '")
          .append(name)
          .append("'으로 표기해요. 이 이름을 정확히 유지하세요.");
    }
    if (!words.isEmpty()) {
      if (sb.length() > 0) sb.append("\n");
      sb.append("- 자주 쓰는 단어: ").append(String.join(", ", words));
      sb.append("\n  녹음에서 비슷하게 들리는 말은 이 단어들로 맞춰 적으세요.");
    }
    return sb.toString();
  }
}

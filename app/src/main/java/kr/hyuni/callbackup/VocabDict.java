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

  // 앞뒤 공백·BOM·연속 공백을 정리한 단어 한 개. null은 빈 문자열.
  static String normalize(String word) {
    if (word == null) return "";
    return word.replace("\ufeff", "").trim().replaceAll("\\s+", " ");
  }

  // 이미 등록된 단어인지(영문 대소문자 무시, 앞뒤 공백 무시).
  static boolean has(String csv, String word) {
    String w = normalize(word);
    if (w.isEmpty()) return false;
    String key = w.toLowerCase(Locale.ROOT);
    for (String existing : parse(csv)) {
      if (existing.toLowerCase(Locale.ROOT).equals(key)) return true;
    }
    return false;
  }

  // '직접 입력'으로 바꾼 단어를 새로 등록할 수 있는지:
  // 한 단어(쉼표 없음)이고 MAX_LEN 이하이며 아직 없고 전체가 MAX_WORDS 미만일 때만 참.
  static boolean canAdd(String csv, String word) {
    String w = normalize(word);
    if (w.isEmpty() || w.length() > MAX_LEN) return false;
    if (w.indexOf(',') >= 0 || w.indexOf('，') >= 0) return false;
    List<String> words = parse(csv);
    if (words.size() >= MAX_WORDS) return false;
    return !has(csv, w);
  }

  // 단어 하나를 더한 저장용 문자열. 등록할 수 없으면 지금 문자열을 정리만 해서 그대로 돌려준다.
  static String addWord(String csv, String word) {
    String w = normalize(word);
    if (!canAdd(csv, w)) return clean(csv);
    List<String> words = parse(csv);
    words.add(w);
    return join(words);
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

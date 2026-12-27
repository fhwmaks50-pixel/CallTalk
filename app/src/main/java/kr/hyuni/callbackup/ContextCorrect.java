package kr.hyuni.callbackup;

import java.util.*;
import org.json.*;

// AI 맥락 교정 응답(JSON 변경 목록)을 해석하고, 확실한 수정만 조용히 적용하며
// 애매하거나 모델이 확인을 요청한 변경은 '확인 필요' 제안으로 남긴다. 순수 자바.
final class ContextCorrect {
  static final String JSON_RULE =
      "\n\n[응답 형식] 위 규칙보다 아래 형식이 우선한다. 설명이나 코드 블록 없이 JSON 객체 하나만 출력하세요.\n"
          + "{\"changes\":[{\"before\":\"대화문에 그대로 있는 원문 구간\",\"after\":\"고친 구간\",\"reason\":\"짧은 한국어 이유\",\"needsConfirm\":false}]}\n"
          + "확실한 오타·받아쓰기 오류만 before→after로 적고, 뜻이 달라질 수 있거나 애매하면 needsConfirm을 true로 두세요. 바꿀 것이 없으면 changes를 빈 배열로 두세요.";

  static final class Change {
    final String before, after, reason;
    final boolean needsConfirm;

    Change(String before, String after, String reason, boolean needsConfirm) {
      this.before = before == null ? "" : before;
      this.after = after == null ? "" : after;
      this.reason = reason == null ? "" : reason;
      this.needsConfirm = needsConfirm;
    }
  }

  static final class Result {
    final String text;
    final int applied;
    final List<Change> pending;

    Result(String text, int applied, List<Change> pending) {
      this.text = text == null ? "" : text;
      this.applied = applied;
      this.pending = pending == null ? new ArrayList<>() : pending;
    }

    boolean changed() {
      return applied > 0;
    }
  }

  // System prompt = 기본/원격 교정 지침 + 형식 규칙 + (상대 이름·자주 쓰는 단어) 힌트.
  static String systemPrompt(PromptConfig cfg, String hint) {
    String base = cfg == null ? PromptConfig.defaults().prompt("correct") : cfg.prompt("correct");
    String h = hint == null ? "" : hint.trim();
    return base + JSON_RULE + (h.isEmpty() ? "" : "\n\n[참고]\n" + h);
  }

  static List<Change> parse(String reply) {
    List<Change> out = new ArrayList<>();
    if (reply == null) return out;
    String s = reply.replace("```json", "").replace("```", "").trim();
    int start = s.indexOf('{'), end = s.lastIndexOf('}');
    int arrStart = s.indexOf('['), arrEnd = s.lastIndexOf(']');
    try {
      JSONArray arr = null;
      if (start >= 0 && end > start) {
        JSONObject root = new JSONObject(s.substring(start, end + 1));
        arr = root.optJSONArray("changes");
      }
      if (arr == null && arrStart >= 0 && arrEnd > arrStart) arr = new JSONArray(s.substring(arrStart, arrEnd + 1));
      if (arr == null) return out;
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.optJSONObject(i);
        if (o == null) continue;
        String before = o.optString("before", "");
        String after = o.optString("after", "");
        if (before.trim().isEmpty() || after.trim().isEmpty() || before.equals(after)) continue;
        out.add(new Change(before, after, o.optString("reason", ""), o.optBoolean("needsConfirm", false)));
        if (out.size() >= 30) break;
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  // 숫자(금액·날짜·전화번호·수량)가 바뀌는 교정은 항상 사용자 확인을 받는다.
  static boolean changesNumbers(String before, String after) {
    String b = before == null ? "" : before.replaceAll("[^0-9]", "");
    String a = after == null ? "" : after.replaceAll("[^0-9]", "");
    return !b.equals(a);
  }

  static int occurrences(String text, String needle) {
    if (text == null || needle == null || needle.isEmpty()) return 0;
    int n = 0, from = 0;
    while (true) {
      int i = text.indexOf(needle, from);
      if (i < 0) break;
      n++;
      from = i + needle.length();
    }
    return n;
  }

  // A change touching more than a short typo span (or crossing line breaks, or touching digits)
  // is treated as ambiguous and left for the user to confirm instead of being written silently.
  static boolean risky(String before, String after) {
    if (before == null || after == null) return true;
    if (before.contains("\n") || after.contains("\n")) return true;
    if (before.length() < 2) return true;
    if (changesNumbers(before, after)) return true;
    double ratio = after.length() / (double) before.length();
    if (ratio < 0.5 || ratio > 1.7) return true;
    int prefix = 0, maxPrefix = Math.min(before.length(), after.length());
    while (prefix < maxPrefix && before.charAt(prefix) == after.charAt(prefix)) prefix++;
    int suffix = 0;
    while (suffix < Math.min(before.length(), after.length()) - prefix
        && before.charAt(before.length() - 1 - suffix) == after.charAt(after.length() - 1 - suffix))
      suffix++;
    int changedSpan = before.length() + after.length() - 2 * (prefix + suffix);
    return changedSpan > 14;
  }

  // Applies confident changes in order (each 'before' must exist in the current text) and keeps
  // uncertain/ambiguous ones as pending suggestions.
  static Result apply(String raw, List<Change> changes) {
    String text = raw == null ? "" : raw;
    int applied = 0;
    List<Change> pending = new ArrayList<>();
    if (changes != null) {
      for (Change c : changes) {
        if (c == null || c.before.trim().isEmpty() || c.after.trim().isEmpty() || c.before.equals(c.after))
          continue;
        int bodyStart = Transcript.headerEnd(text);
        if (bodyStart < 0) bodyStart = 0;
        String body = text.substring(bodyStart);
        if (!body.contains(c.before)) continue;
        boolean repeated = occurrences(body, c.before) > 1;
        boolean confirm = c.needsConfirm || repeated || risky(c.before, c.after);
        if (confirm) {
          pending.add(new Change(c.before, c.after, c.reason, true));
          continue;
        }
        int at = text.indexOf(c.before, bodyStart);
        if (at < 0) continue;
        text = text.substring(0, at) + c.after + text.substring(at + c.before.length());
        applied++;
      }
    }
    return new Result(text, applied, pending);
  }

  // '직접 입력'으로 받은 대체 문구를 다듬는다. 앞뒤 공백과 CRLF를 정리하고,
  // 비었거나 원문(before)과 똑같으면 빈 문자열을 돌려준다(적용하지 않음).
  static String customReplacement(String before, String userText) {
    String text =
        userText == null ? "" : userText.replace("\r\n", "\n").replace('\r', '\n').trim();
    if (text.isEmpty()) return "";
    if (before != null && text.equals(before.trim())) return "";
    return text;
  }

  static List<Integer> positions(String text, String before) {
    List<Integer> hits = new ArrayList<>();
    if (text == null || before == null || before.isEmpty()) return hits;
    int start = Math.max(0, Transcript.headerEnd(text));
    for (int i = text.indexOf(before, start); i >= 0; i = text.indexOf(before, i + before.length()))
      hits.add(i);
    return hits;
  }

  static String applyConfirmed(String raw, String before, String after) {
    List<Integer> hits = positions(raw, before);
    if (hits.size() != 1) return raw == null ? "" : raw;
    return replaceAt(raw, before, after, hits.get(0));
  }

  static String replaceAt(String raw, String before, String after, int at) {
    if (raw == null || before == null || before.isEmpty() || after == null
        || at < Math.max(0, Transcript.headerEnd(raw)) || !raw.startsWith(before, at)) return raw;
    return raw.substring(0, at) + after + raw.substring(at + before.length());
  }

  static List<Change> checkedReply(String reply) throws java.io.IOException {
    try {
      String body = reply.replace("```json", "").replace("```", "").trim();
      JSONArray rows = body.startsWith("[") ? new JSONArray(body) : new JSONObject(body).getJSONArray("changes");
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        if (!(row.get("before") instanceof String) || !(row.get("after") instanceof String)
            || row.getString("before").trim().isEmpty() || row.getString("after").trim().isEmpty())
          throw new java.io.IOException();
      }
      return parse(new JSONObject().put("changes", rows).toString());
    } catch (Exception malformed) { throw new java.io.IOException("incomplete", malformed); }
  }
}

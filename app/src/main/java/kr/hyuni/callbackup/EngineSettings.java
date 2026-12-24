package kr.hyuni.callbackup;

import java.util.*;

// Engine registry, friendly copy and the 1순위 → 2순위 → … priority rules for AI transcription.
// Pure Java so the host unit tests can exercise ordering and fallback selection directly.
final class EngineSettings {
  static final String GEMINI = "gemini", GROQ = "groq", DEEPGRAM = "deepgram", OPENAI = "openai";
  // On-device whisper.cpp engine. Included in ordering only while its model + native lib are ready.
  static final String WHISPER = "whisper";
  static final String[] ENGINES = {GEMINI, GROQ, DEEPGRAM, OPENAI};
  static final String DEFAULT_PRIORITY = "gemini,groq,deepgram,openai";
  static final String PREF_PRIORITY = "aiPriority";

  static String name(String id) {
    if (GEMINI.equals(id)) return "Gemini";
    if (GROQ.equals(id)) return "Groq";
    if (DEEPGRAM.equals(id)) return "Deepgram";
    if (OPENAI.equals(id)) return "ChatGPT";
    if (WHISPER.equals(id)) return "내 폰에서 정리 (whisper.cpp)";
    return id == null ? "" : id;
  }

  static String badge(String id) {
    if (GEMINI.equals(id) || GROQ.equals(id)) return "무료";
    if (DEEPGRAM.equals(id)) return "무료 체험";
    if (OPENAI.equals(id)) return "유료";
    if (WHISPER.equals(id)) return "무료";
    return "";
  }

  // One friendly line shown under each engine name in the settings card and 다시 전사 sheet.
  static String summary(String id) {
    if (GEMINI.equals(id)) return "무료 · 화자 구분까지 · 기본 추천";
    if (GROQ.equals(id)) return "무료 · 아주 빠름 · 화자 구분 없음";
    if (DEEPGRAM.equals(id)) return "가입 시 $200 무료 체험(수백 시간 분량) · 화자 자동 구분";
    if (OPENAI.equals(id)) return "유료 · OpenAI 키가 필요해요";
    if (WHISPER.equals(id)) return "폰 안에서만 · 키 없음 · 화자 분리 없음";
    return "";
  }

  // Secret name inside EncryptedSharedPreferences. Gemini and OpenAI keep the names v2.5 used.
  static String keyName(String id) {
    if (GEMINI.equals(id)) return "gemini";
    if (GROQ.equals(id)) return "groq";
    if (DEEPGRAM.equals(id)) return "deepgram";
    if (OPENAI.equals(id)) return "key";
    return id == null ? "" : id;
  }

  // Legacy v2.5 preference that turns automatic transcription of new calls on for this engine.
  static String legacyPref(String id) {
    if (GEMINI.equals(id)) return "geminiAt";
    if (OPENAI.equals(id)) return "enabled";
    return null;
  }

  static String prefOn(String id) {
    return "aiOn_" + id;
  }

  static String siteName(String id) {
    if (GEMINI.equals(id)) return "Google AI Studio";
    if (GROQ.equals(id)) return "Groq Console";
    if (DEEPGRAM.equals(id)) return "Deepgram Console";
    if (OPENAI.equals(id)) return "OpenAI API Keys";
    return "";
  }

  static String site(String id) {
    if (GEMINI.equals(id)) return "https://aistudio.google.com/apikey";
    if (GROQ.equals(id)) return "https://console.groq.com/keys";
    if (DEEPGRAM.equals(id)) return "https://console.deepgram.com/";
    if (OPENAI.equals(id)) return "https://platform.openai.com/api-keys";
    return "";
  }

  static boolean isEngine(String id) {
    for (String e : ENGINES) if (e.equals(id)) return true;
    return false;
  }

  static boolean isWhisper(String id) {
    return WHISPER.equals(id);
  }

  // Always returns all four base engines exactly once: unknown entries dropped, missing ones appended.
  static List<String> parsePriority(String csv) {
    return parsePriority(csv, false);
  }

  // When the device model is ready, whisper is appended last as the default fallback unless the
  // saved order already places it somewhere (the user may move it up to 1st with the arrows).
  static List<String> parsePriority(String csv, boolean whisperReady) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    if (csv != null)
      for (String piece : csv.split(",")) {
        String s = piece.trim().toLowerCase(Locale.ROOT);
        if (isEngine(s) || (whisperReady && isWhisper(s))) out.add(s);
      }
    for (String e : ENGINES) out.add(e);
    if (whisperReady) out.add(WHISPER);
    return new ArrayList<>(out);
  }

  static String join(List<String> order) {
    return String.join(",", parsePriority(order == null ? "" : String.join(",", order)));
  }

  static String join(List<String> order, boolean whisperReady) {
    return String.join(
        ",", parsePriority(order == null ? "" : String.join(",", order), whisperReady));
  }

  // Keeps a saved whisper position even while the model is not downloaded yet (no engine added).
  static String normalizeSavedCsv(String csv) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    if (csv != null)
      for (String piece : csv.split(",")) {
        String s = piece.trim().toLowerCase(Locale.ROOT);
        if (isEngine(s) || isWhisper(s)) out.add(s);
      }
    for (String e : ENGINES) out.add(e);
    return String.join(",", out);
  }

  // Editable order: all base engines plus whisper. A saved whisper token keeps its place even
  // while the model is not ready, and is appended last only when the model is ready.
  private static List<String> orderForEdit(String csv, boolean whisperReady) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    if (csv != null)
      for (String piece : csv.split(",")) {
        String s = piece.trim().toLowerCase(Locale.ROOT);
        if (isEngine(s) || isWhisper(s)) out.add(s);
      }
    for (String e : ENGINES) out.add(e);
    if (whisperReady) out.add(WHISPER);
    return new ArrayList<>(out);
  }

  // Reordering never drops a saved whisper token, even while whisperReady is false.
  private static String joinForEdit(List<String> order, boolean whisperReady) {
    return String.join(",", orderForEdit(String.join(",", order), whisperReady));
  }

  // Moves an engine one place up (delta -1) or down (delta +1); out-of-range moves change nothing.
  static String move(String csv, String id, int delta) {
    List<String> order = parsePriority(csv);
    int i = order.indexOf(id), j = i + delta;
    if (i < 0 || j < 0 || j >= order.size()) return join(order);
    Collections.swap(order, i, j);
    return join(order);
  }

  // v1.2.0: 모든 준비된(켜져 있고 키가 있는) 엔진을 우선순위 순서대로 돌려준다.
  // 1순위가 용량 초과·전사 실패로 막히면 그 다음 순위로 자동 전환할 때 쓴다.
  static List<String> readyList(List<String> order, Set<String> enabled, Set<String> keys) {
    List<String> out = new ArrayList<>();
    if (order == null) return out;
    for (String id : order) {
      if (id == null || !(isEngine(id) || isWhisper(id))) continue;
      boolean on = enabled != null && enabled.contains(id);
      boolean key = keys != null && keys.contains(id);
      if (on && key && !out.contains(id)) out.add(id);
    }
    return out;
  }

  // 한 파일에 시도할 엔진 순서: 처음 고른 엔진을 맨 앞에 두고, 나머지 준비된 엔진을 우선순위대로 잇는다.
  static List<String> fallbackOrder(
      String priorityCsv, Set<String> enabled, Set<String> keys, String first, boolean whisperReady) {
    List<String> out = new ArrayList<>(readyList(parsePriority(priorityCsv, whisperReady), enabled, keys));
    if (first != null && !first.isEmpty()) {
      out.remove(first);
      out.add(0, first);
    }
    return out;
  }

  // 다른 엔진으로 넘겨 볼 가치가 있는 실패인지.
  // 413(용량 초과)·incomplete(전사 실패)·HTTP/Gemini 오류·네트워크 오류는 다음 순위로 넘기고,
  // 파일 변경·백업 증명·로그인처럼 엔진을 바꿔도 해결되지 않는 문제는 넘기지 않는다.
  static boolean shouldFallback(String message) {
    String m = message == null ? "" : message.trim();
    if (m.isEmpty()) return true;
    switch (m) {
      case "changed":
      case "login":
      case "consent":
      case "proof":
      case "id":
      case "session":
      case "delete":
      case "uncertain":
      case "media":
        return false;
      default:
        return true;
    }
  }

  // First engine in priority order that is switched on and has a key; empty when none is ready.
  static String choose(List<String> order, Set<String> enabled, Set<String> keys) {
    if (order == null) return "";
    for (String id : order) {
      if (id == null || !(isEngine(id) || isWhisper(id))) continue;
      boolean on = enabled != null && enabled.contains(id);
      boolean key = keys != null && keys.contains(id);
      if (on && key) return id;
    }
    return "";
  }

  // Connected (key saved & switched on) engines come first in priority order, then the rest.
  static List<String> ordered(String csv, Set<String> connected) {
    return ordered(csv, connected, false);
  }

  static List<String> ordered(String csv, Set<String> connected, boolean whisperReady) {
    List<String> order = parsePriority(csv, whisperReady);
    List<String> out = new ArrayList<>();
    for (String e : order) if (connected != null && connected.contains(e)) out.add(e);
    for (String e : order) if (connected == null || !connected.contains(e)) out.add(e);
    return out;
  }

  static List<String> ordered(List<String> order, Set<String> connected) {
    return ordered(order == null ? "" : String.join(",", order), connected, false);
  }

  // Moves an engine up/down only among the connected engines; out-of-range moves change nothing.
  static String moveConnected(String csv, String id, int delta, Set<String> connected) {
    return moveConnected(csv, id, delta, connected, false);
  }

  static String moveConnected(
      String csv, String id, int delta, Set<String> connected, boolean whisperReady) {
    List<String> order = orderForEdit(csv, whisperReady);
    if (connected == null || !connected.contains(id)) return joinForEdit(order, whisperReady);
    List<String> group = new ArrayList<>();
    for (String e : order) if (connected.contains(e)) group.add(e);
    int i = group.indexOf(id), j = i + delta;
    if (i < 0 || j < 0 || j >= group.size()) return joinForEdit(order, whisperReady);
    String other = group.get(j);
    Collections.swap(order, order.indexOf(id), order.indexOf(other));
    return joinForEdit(order, whisperReady);
  }

  static boolean canMoveConnected(String csv, String id, int delta, Set<String> connected) {
    return canMoveConnected(csv, id, delta, connected, false);
  }

  static boolean canMoveConnected(
      String csv, String id, int delta, Set<String> connected, boolean whisperReady) {
    if (connected == null || !connected.contains(id)) return false;
    List<String> group = new ArrayList<>();
    for (String e : orderForEdit(csv, whisperReady)) if (connected.contains(e)) group.add(e);
    int i = group.indexOf(id), j = i + delta;
    return i >= 0 && j >= 0 && j < group.size();
  }

  // Convenience wrapper used by callers that only know the comma-separated priority string.
  static List<String> readyList(String priorityCsv, Set<String> enabled, Set<String> keys) {
    return readyList(parsePriority(priorityCsv == null ? "" : priorityCsv), enabled, keys);
  }

  // Natural-language search prefers Gemini when a key exists, otherwise OpenAI.
  static String searchEngine(Set<String> keys) {
    if (keys == null) return "";
    if (keys.contains(GEMINI)) return GEMINI;
    if (keys.contains(OPENAI)) return OPENAI;
    return "";
  }
}

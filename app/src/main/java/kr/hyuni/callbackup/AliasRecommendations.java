package kr.hyuni.callbackup;

import java.util.*;
import org.json.*;

// Drive 통화녹음_백업/_별칭추천.json 의 추천 이름 파싱과
// '사용자 별칭 vs AI 자동 이름' 우선순위 규칙(순수 자바, Android 의존 없음).
//
// 파일 형식:
// { "01011112222": { "display": "010-1111-2222", "type": "mobile", "call_count": 1,
//                    "sample_file": "...", "suggestions": ["...", "...", "..."],
//                    "status": "recommended" }, ... }
// - 키는 ContactAliases.aliasKey(...)로 정규화해 tel:<숫자> 키로 통일한다.
// - 추천은 번호당 최대 3개, 빈 추천·미확정(unknown/silent 등) 항목은 버린다.
final class AliasRecommendations {
  static final String FILE_NAME = "_별칭추천.json";
  static final long MAX_BYTES = 8L * 1024 * 1024;
  static final long CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000; // 하루 한 번만 Drive에 확인
  static final String STATUS_RECOMMENDED = "recommended";

  private AliasRecommendations() {}

  // 화면에 보여 줄 이름과 AI 배지 여부.
  static final class Resolved {
    final String name;
    final boolean ai;

    Resolved(String name, boolean ai) {
      this.name = name == null ? "" : name;
      this.ai = ai;
    }
  }

  static Map<String, List<String>> parse(String json) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    if (json == null) return out;
    String body = json.replace("\ufeff", "").trim();
    if (body.isEmpty()) return out;
    JSONObject root;
    try {
      root = new JSONObject(body);
    } catch (Exception e) {
      return out; // 깨진 JSON은 조용히 빈 추천으로 다룬다
    }
    Iterator<String> keys = root.keys();
    while (keys.hasNext()) {
      String rawKey = keys.next();
      if (rawKey == null) continue;
      String key = ContactAliases.aliasKey(rawKey);
      if (!key.startsWith("tel:")) continue; // 전화번호 키만 받는다
      JSONObject entry = root.optJSONObject(rawKey);
      if (entry == null) continue;
      String status = entry.optString("status", "").trim();
      if (!status.isEmpty() && !STATUS_RECOMMENDED.equalsIgnoreCase(status)) continue;
      JSONArray arr = entry.optJSONArray("suggestions");
      if (arr == null || arr.length() == 0) continue;
      List<String> list = new ArrayList<>();
      for (int i = 0; i < arr.length() && list.size() < ContactAliases.MAX_SUGGESTIONS; i++) {
        Object item = arr.opt(i);
        if (item instanceof String) ContactAliases.addSuggestion(list, (String) item);
      }
      if (list.isEmpty()) continue;
      out.put(key, list);
    }
    return out;
  }

  // 목록 맨 앞의 쓸 수 있는 추천 1개(비어 있으면 "").
  static String top(List<String> suggestions) {
    if (suggestions == null) return "";
    for (String s : suggestions) {
      if (s != null && !s.trim().isEmpty()) return s.trim();
    }
    return "";
  }

  // 표시 이름 결정:
  // 1) 사용자가 정한 별칭이 있으면 그 이름(배지 없음)
  // 2) 없으면, 연락처에 없는 전화번호에 한해 AI 추천 1번(배지 표시)
  // 3) 그것도 없으면 원래 제목(전화번호)
  static Resolved resolve(
      String raw, String userAlias, String aiAuto, List<String> suggestions, boolean inContacts) {
    String fallback = raw == null ? "" : raw;
    String alias = userAlias == null ? "" : userAlias.trim();
    if (!alias.isEmpty()) return new Resolved(alias, false);
    if (inContacts || !ContactAliases.isPhoneOnly(fallback)) return new Resolved(fallback, false);
    String auto = aiAuto == null ? "" : aiAuto.trim();
    if (auto.isEmpty()) auto = top(suggestions);
    if (auto.isEmpty()) return new Resolved(fallback, false);
    return new Resolved(auto, true);
  }

  // 다시 Drive에 파일이 바뀌었는지 확인할 때가 됐는지(처음이거나 24시간 지남).
  static boolean dueForCheck(long nowMs, long lastCheckedMs) {
    if (lastCheckedMs <= 0) return true;
    if (nowMs < lastCheckedMs) return true;
    return nowMs - lastCheckedMs >= CHECK_INTERVAL_MS;
  }

  // 받아 둔 파일과 원격 modifiedTime이 다르거나 한 번도 반영하지 않았는지.
  static boolean needsApply(String remoteModified, String storedModified) {
    String remote = remoteModified == null ? "" : remoteModified.trim();
    String stored = storedModified == null ? "" : storedModified.trim();
    if (stored.isEmpty()) return true;
    return !stored.equals(remote);
  }
}

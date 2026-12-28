package kr.hyuni.callbackup;

import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

// 약속 후보 영구 저장소의 순수 JSON 규칙(v1.2.6). 파일 입출력은 CalendarStore가 맡는다.
// - "calls": 통화 파일 키 → {txt, audio, event, status, eventId, calendarId, at, anchor}
// - "created": 이미 등록한 약속 키(통화 파일 키 + 날짜|시각|정규화 제목) 목록 → 중복 생성 방지
final class CalendarStoreData {
  static final String STATUS_SUGGESTED = "suggested";
  static final String STATUS_REGISTERED = "registered";
  static final String STATUS_IGNORED = "ignored";
  static final String STATUS_DUPLICATE = "duplicate";
  static final int MAX_CREATED = 2000;
  static final int MAX_CALLS = 500;

  private CalendarStoreData() {}

  static JSONObject empty() {
    JSONObject root = new JSONObject();
    try {
      root.put("calls", new JSONObject());
      root.put("created", new JSONArray());
    } catch (Exception ignored) {
    }
    return root;
  }

  static JSONObject parse(String raw) {
    if (raw == null || raw.trim().isEmpty()) return empty();
    try {
      JSONObject root = new JSONObject(raw);
      if (!(root.opt("calls") instanceof JSONObject)) root.put("calls", new JSONObject());
      if (!(root.opt("created") instanceof JSONArray)) root.put("created", new JSONArray());
      return root;
    } catch (Exception e) {
      return empty();
    }
  }

  static String serialize(JSONObject root) {
    return root == null ? empty().toString() : root.toString();
  }

  static String callKey(String txtId, String audioName) {
    String txt = txtId == null ? "" : txtId.trim();
    if (!txt.isEmpty()) return "t:" + txt;
    String audio = audioName == null ? "" : audioName.trim();
    if (!audio.isEmpty()) return "a:" + audio.toLowerCase(Locale.ROOT);
    return "";
  }

  static JSONObject calls(JSONObject root) {
    JSONObject c = root == null ? null : root.optJSONObject("calls");
    return c == null ? new JSONObject() : c;
  }

  static JSONArray created(JSONObject root) {
    JSONArray a = root == null ? null : root.optJSONArray("created");
    return a == null ? new JSONArray() : a;
  }

  // 새 후보를 기록한다. 이미 등록·무시로 끝난 통화는 덮어쓰지 않는다(같은 통화 재처리 보호).
  static JSONObject putCall(JSONObject root, String key, JSONObject record) {
    if (root == null || key == null || key.isEmpty() || record == null) return record;
    try {
      JSONObject calls = root.optJSONObject("calls");
      if (calls == null) {
        calls = new JSONObject();
        root.put("calls", calls);
      }
      JSONObject old = calls.optJSONObject(key);
      if (old != null) {
        String st = old.optString("status", "");
        if (STATUS_REGISTERED.equals(st) || STATUS_IGNORED.equals(st)) return old;
      }
      if (!calls.has(key) && calls.length() >= MAX_CALLS) trimCalls(calls);
      calls.put(key, record);
    } catch (Exception ignored) {
    }
    return record;
  }

  // 한도에 닿으면 완료·무시된 오래된 기록부터 정리하고, 확인 대기(suggested)는 최대한 남긴다.
  private static void trimCalls(JSONObject calls) {
    try {
      List<String> keys = new ArrayList<>();
      Iterator<String> it = calls.keys();
      while (it.hasNext()) keys.add(it.next());
      Comparator<String> order =
          new Comparator<String>() {
            public int compare(String a, String b) {
              JSONObject ra = calls.optJSONObject(a), rb = calls.optJSONObject(b);
              int sa = ra != null && STATUS_SUGGESTED.equals(ra.optString("status", "")) ? 1 : 0;
              int sb = rb != null && STATUS_SUGGESTED.equals(rb.optString("status", "")) ? 1 : 0;
              if (sa != sb) return sa - sb;
              long ta = ra == null ? 0 : ra.optLong("at", 0);
              long tb = rb == null ? 0 : rb.optLong("at", 0);
              return Long.compare(ta, tb);
            }
          };
      keys.sort(order);
      for (int i = 0; i < keys.size() / 4; i++) calls.remove(keys.get(i));
    } catch (Exception ignored) {
    }
  }

  // 통화 파일 키(txt id) 또는 오디오 파일 이름으로 후보를 찾는다.
  static JSONObject find(JSONObject root, String txtId, String audioName) {
    String key = findKey(root, txtId, audioName);
    return key.isEmpty() ? null : calls(root).optJSONObject(key);
  }

  static String findKey(JSONObject root, String txtId, String audioName) {
    JSONObject calls = calls(root);
    String direct = callKey(txtId, audioName);
    if (!direct.isEmpty() && calls.has(direct)) return direct;
    String txt = txtId == null ? "" : txtId.trim();
    String audio = audioName == null ? "" : audioName.trim();
    if (txt.isEmpty() && audio.isEmpty()) return "";
    Iterator<String> it = calls.keys();
    while (it.hasNext()) {
      String k = it.next();
      JSONObject rec = calls.optJSONObject(k);
      if (rec == null) continue;
      // 전사 id가 있으면 그것만으로 찾는다(다른 통화를 파일명만으로 잘못 잇지 않게).
      if (!txt.isEmpty()) {
        if (txt.equals(rec.optString("txt", ""))) return k;
        continue;
      }
      String a = rec.optString("audio", "");
      if (!a.isEmpty()
          && (a.equalsIgnoreCase(audio) || CalendarStoreData.stem(a).equalsIgnoreCase(CalendarStoreData.stem(audio))))
        return k;
    }
    return "";
  }

  static JSONObject removeCall(JSONObject root, String key) {
    JSONObject calls = calls(root);
    if (key == null || key.isEmpty() || !calls.has(key)) return null;
    JSONObject removed = calls.optJSONObject(key);
    calls.remove(key);
    return removed;
  }

  static String stem(String name) {
    String n = name == null ? "" : name.trim();
    int dot = n.lastIndexOf('.');
    return dot > 0 ? n.substring(0, dot) : n;
  }

  static JSONObject setStatus(JSONObject root, String key, String status, long eventId) {
    JSONObject calls = calls(root);
    JSONObject rec = key == null ? null : calls.optJSONObject(key);
    if (rec == null) return null;
    try {
      rec.put("status", status);
      // 0 이면 이전 식별자를 지운다(외부 캘린더에서 등록한 경우 등).
      rec.put("eventId", Math.max(0, eventId));
      // 최초 감지 시각(at)은 그대로 두고, 마지막 상태 변경 시각을 따로 남긴다.
      rec.put("updatedAt", System.currentTimeMillis());
    } catch (Exception ignored) {
    }
    return rec;
  }

  static boolean isCreated(JSONObject root, String dedupeKey) {
    if (dedupeKey == null || dedupeKey.isEmpty()) return false;
    JSONArray a = created(root);
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o != null && dedupeKey.equals(o.optString("k", ""))) return true;
    }
    return false;
  }

  static JSONObject addCreated(JSONObject root, String dedupeKey, long now) {
    if (root == null || dedupeKey == null || dedupeKey.isEmpty()) return root;
    try {
      JSONArray a = root.optJSONArray("created");
      if (a == null) {
        a = new JSONArray();
        root.put("created", a);
      }
      if (isCreated(root, dedupeKey)) return root;
      a.put(new JSONObject().put("k", dedupeKey).put("at", now));
      while (a.length() > MAX_CREATED) a.remove(0);
    } catch (Exception ignored) {
    }
    return root;
  }

  // 되돌리기([삭제]) 후에는 같은 약속을 다시 등록할 수 있게 기록에서 빼 둔다.
  static JSONObject forgetCreated(JSONObject root, String dedupeKey) {
    if (root == null || dedupeKey == null || dedupeKey.isEmpty()) return root;
    try {
      JSONArray a = root.optJSONArray("created");
      if (a == null) return root;
      JSONArray kept = new JSONArray();
      for (int i = 0; i < a.length(); i++) {
        JSONObject o = a.optJSONObject(i);
        if (o != null && dedupeKey.equals(o.optString("k", ""))) continue;
        if (o != null) kept.put(o);
      }
      root.put("created", kept);
    } catch (Exception ignored) {
    }
    return root;
  }

  static int countByStatus(JSONObject root, String status) {
    int n = 0;
    Iterator<String> it = calls(root).keys();
    while (it.hasNext()) {
      JSONObject rec = calls(root).optJSONObject(it.next());
      if (rec != null && status.equals(rec.optString("status", ""))) n++;
    }
    return n;
  }

  static JSONObject latest(JSONObject root) {
    JSONObject best = null;
    long at = -1;
    Iterator<String> it = calls(root).keys();
    while (it.hasNext()) {
      JSONObject rec = calls(root).optJSONObject(it.next());
      if (rec == null) continue;
      long t = rec.optLong("at", 0);
      if (t > at) {
        at = t;
        best = rec;
      }
    }
    return best;
  }
}

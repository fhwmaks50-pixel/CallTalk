package kr.hyuni.callbackup;

import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

// v1.2.0: 백업은 끝났지만 아직 대화록(.txt)이 만들어지지 않은 통화를 기록해 두고,
// 통화 목록 맨 위에 "AI가 대화록을 작성 중입니다…" 한 줄 요약처럼 보여 준다.
// - Backup/BacklogWorker가 전사를 시작할 때 mark(), 끝나거나 보류를 풀 때 clear().
// - 30분이 지난 표시는 비정상 종료로 보고 보여 주지 않는다(fresh()).
final class PendingTranscribe {
  static final String PREF = "pendingTranscribe";
  static final long STALE_MS = 30L * 60 * 1000;
  static final String MESSAGE = "AI가 대화록을 작성 중입니다. 잠시만 기다려 주세요.";

  static final class Item {
    final String key, name;
    final long at;

    Item(String key, String name, long at) {
      this.key = key == null ? "" : key;
      this.name = name == null ? "" : name;
      this.at = at;
    }
  }

  private PendingTranscribe() {}

  static synchronized void mark(Vault v, String key, String name) {
    if (v == null || v.p == null || key == null || key.isEmpty() || name == null || name.isEmpty())
      return;
    List<Item> items = parse(v.p.getString(PREF, ""));
    items.removeIf(i -> i.key.equals(key));
    items.add(new Item(key, name, System.currentTimeMillis()));
    v.p.edit().putString(PREF, encode(items)).apply();
  }

  static synchronized void clear(Vault v, String key) {
    if (v == null || v.p == null || key == null || key.isEmpty()) return;
    List<Item> items = parse(v.p.getString(PREF, ""));
    if (items.removeIf(i -> i.key.equals(key))) v.p.edit().putString(PREF, encode(items)).apply();
  }

  // 지금 화면에 보여 줄 대기 항목(오래된 표시는 숨긴다).
  static List<Item> active(SharedPreferences p, long now) {
    if (p == null) return Collections.emptyList();
    try {
      return fresh(p.getString(PREF, ""), now);
    } catch (Exception e) {
      return Collections.emptyList();
    }
  }

  static List<Item> fresh(String json, long now) {
    List<Item> out = new ArrayList<>();
    for (Item i : parse(json)) {
      if (i.key.isEmpty() || i.name.isEmpty()) continue;
      if (i.at <= 0) continue;
      if (now >= i.at && now - i.at > STALE_MS) continue;
      out.add(i);
    }
    return out;
  }

  static String encode(List<Item> items) {
    JSONArray arr = new JSONArray();
    if (items != null) {
      for (Item i : items) {
        if (i == null || i.key.isEmpty() || i.name.isEmpty()) continue;
        try {
          arr.put(
              new JSONObject()
                  .put("key", i.key)
                  .put("name", i.name)
                  .put("at", i.at));
        } catch (JSONException ignored) {
        }
      }
    }
    return arr.toString();
  }

  static List<Item> parse(String json) {
    List<Item> out = new ArrayList<>();
    if (json == null || json.trim().isEmpty()) return out;
    try {
      JSONArray arr = new JSONArray(json);
      for (int idx = 0; idx < arr.length(); idx++) {
        JSONObject o = arr.optJSONObject(idx);
        if (o == null) continue;
        String key = o.optString("key", "").trim();
        String name = o.optString("name", "").trim();
        long at = o.optLong("at", 0);
        if (key.isEmpty() || name.isEmpty()) continue;
        out.add(new Item(key, name, at));
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  // 목록의 한 줄 요약처럼 보여 줄 보조 문구: "시어머니 · 통화 시어머니_261224_083304.m4a" / "시어머니 외 2건"
  static String subtitle(List<Item> items) {
    if (items == null || items.isEmpty()) return "";
    Item first = items.get(0);
    String who = Transcript.contact(first.name);
    if (items.size() == 1) return who + " · " + first.name;
    return who + " 외 " + (items.size() - 1) + "건";
  }

  static String signature(List<Item> items) {
    if (items == null || items.isEmpty()) return "";
    StringBuilder sb = new StringBuilder();
    for (Item i : items) {
      if (sb.length() > 0) sb.append(',');
      sb.append(i.key);
    }
    return sb.toString();
  }
}

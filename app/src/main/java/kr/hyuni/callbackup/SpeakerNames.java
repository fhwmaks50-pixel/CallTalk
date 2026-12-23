package kr.hyuni.callbackup;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

// 녹음 방(단톡방)에서 화자에게 나중에 붙이는 이름.
// 전사문의 화자 라벨(나 / 상대 / 화자 1 / 화자 2 …)은 그대로 두고, 화면에 보이는 이름만 따로 보관한다.
final class SpeakerNames {
  static final String PREFS = "speaker_names";

  private SpeakerNames() {}

  static SharedPreferences prefs(Context c) {
    return c.getApplicationContext().getSharedPreferences(PREFS, 0);
  }

  static Map<String, String> load(Context c, String id) {
    Map<String, String> out = new LinkedHashMap<>();
    if (c == null || id == null || id.isEmpty()) return out;
    try {
      String raw = prefs(c).getString(id, "");
      if (raw == null || raw.trim().isEmpty()) return out;
      JSONObject o = new JSONObject(raw);
      Iterator<String> it = o.keys();
      while (it.hasNext()) {
        String k = it.next();
        String v = o.optString(k, "");
        if (!k.trim().isEmpty() && !v.trim().isEmpty()) out.put(k, v.trim());
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static boolean has(Context c, String id, String label) {
    return label != null && load(c, id).containsKey(label);
  }

  // 화면에 보일 이름: 내가 붙인 이름이 있으면 그것, 없으면 기본 라벨 그대로.
  static String display(Context c, String id, String label) {
    String base = label == null || label.trim().isEmpty() ? "화자" : label.trim();
    String custom = load(c, id).get(base);
    return custom == null || custom.isEmpty() ? base : custom;
  }

  // 빈 이름이거나 기본 라벨과 같으면 '지정 해제'로 본다.
  static Map<String, String> put(Map<String, String> map, String label, String name) {
    if (map == null) map = new LinkedHashMap<>();
    String l = label == null ? "" : label.trim();
    String n = name == null ? "" : name.trim();
    if (l.isEmpty()) return map;
    if (n.isEmpty() || n.equals(l)) map.remove(l);
    else map.put(l, n.length() > 20 ? n.substring(0, 20).trim() : n);
    return map;
  }

  static void set(Context c, String id, String label, String name) {
    if (c == null || id == null || id.isEmpty()) return;
    Map<String, String> map = load(c, id);
    put(map, label, name);
    try {
      JSONObject o = new JSONObject();
      for (Map.Entry<String, String> e : map.entrySet()) o.put(e.getKey(), e.getValue());
      SharedPreferences.Editor ed = prefs(c).edit();
      if (map.isEmpty()) ed.remove(id);
      else ed.putString(id, o.toString());
      ed.apply();
    } catch (Exception ignored) {
    }
  }

  // 전사문에 실제로 나온 화자 라벨을 처음 나온 순서대로.
  static List<String> speakers(Transcript t) {
    List<String> out = new ArrayList<>();
    if (t == null) return out;
    for (Transcript.Line line : t.lines) {
      String w = line.who == null ? "" : line.who.trim();
      if (!w.isEmpty() && !out.contains(w)) out.add(w);
    }
    return out;
  }

  static int count(Transcript t) {
    return speakers(t).size();
  }

  // '나'를 맨 앞에, 나머지는 전사문에 나온 순서대로.
  static List<String> orderedSpeakers(Transcript t) {
    List<String> all = speakers(t);
    List<String> out = new ArrayList<>();
    if (all.remove("나")) out.add("나");
    out.addAll(all);
    return out;
  }
}

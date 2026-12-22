package kr.hyuni.callbackup;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import org.json.*;

// 사용자 확인이 필요한 AI 교정 제안을 앱 저장소의 작은 JSON 파일에 모아 둔다. 순수 자바.
final class ContextPending {
  static final String FILE = "context_pending.json";
  static final int MAX = 60;

  static final class Item {
    String id = "", title = "", before = "", after = "", reason = "";
    long at;

    Item() {}

    Item(String id, String title, String before, String after, String reason, long at) {
      this.id = id == null ? "" : id;
      this.title = title == null ? "" : title;
      this.before = before == null ? "" : before;
      this.after = after == null ? "" : after;
      this.reason = reason == null ? "" : reason;
      this.at = at;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("id", id)
          .put("title", title)
          .put("before", before)
          .put("after", after)
          .put("reason", reason)
          .put("at", at);
    }

    static Item from(JSONObject o) {
      return new Item(
          o.optString("id", ""),
          o.optString("title", ""),
          o.optString("before", ""),
          o.optString("after", ""),
          o.optString("reason", ""),
          o.optLong("at", 0));
    }
  }

  static List<Item> load(File f) {
    List<Item> out = new ArrayList<>();
    if (f == null || !f.isFile()) return out;
    try {
      String body = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
      JSONArray arr = new JSONObject(body).optJSONArray("items");
      if (arr == null) return out;
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.optJSONObject(i);
        if (o == null) continue;
        Item it = Item.from(o);
        if (it.id.isEmpty() || it.before.isEmpty() || it.after.isEmpty()) continue;
        out.add(it);
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static boolean save(File f, List<Item> items) {
    if (f == null) return false;
    try {
      JSONArray arr = new JSONArray();
      List<Item> list = items == null ? Collections.emptyList() : items;
      for (Item it : list) arr.put(it.json());
      String body = new JSONObject().put("version", 1).put("items", arr).toString();
      File dir = f.getParentFile();
      if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
      File tmp = new File(dir, f.getName() + ".tmp");
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        out.write(body.getBytes(StandardCharsets.UTF_8));
      }
      try {
        Files.move(
            tmp.toPath(),
            f.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException atomicUnsupported) {
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
      }
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  static boolean add(File f, String id, String title, List<ContextCorrect.Change> changes, long at) {
    if (f == null || id == null || id.isEmpty() || changes == null || changes.isEmpty()) return false;
    List<Item> items = load(f);
    for (ContextCorrect.Change c : changes) {
      boolean duplicate = false;
      for (Item old : items)
        if (old.id.equals(id) && old.before.equals(c.before)) duplicate = true;
      if (!duplicate) items.add(new Item(id, title, c.before, c.after, c.reason, at));
    }
    while (items.size() > MAX) items.remove(0);
    return save(f, items);
  }

  static List<Item> forCall(File f, String id) {
    List<Item> out = new ArrayList<>();
    if (id == null) return out;
    for (Item it : load(f)) if (it.id.equals(id)) out.add(it);
    return out;
  }

  static boolean remove(File f, String id, String before) {
    List<Item> items = load(f);
    boolean changed = items.removeIf(it -> it.id.equals(id) && it.before.equals(before));
    return changed && save(f, items);
  }

  static boolean removeCall(File f, String id) {
    List<Item> items = load(f);
    boolean changed = items.removeIf(it -> it.id.equals(id));
    return changed && save(f, items);
  }
}

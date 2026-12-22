package kr.hyuni.callbackup;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import org.json.*;

// Durable queue of local transcript edits waiting for a quiet background Drive upload.
// Kept free of Android imports so the host unit tests can exercise it directly.
final class PendingEdits {
  static final int VERSION = 1;

  static final class Item {
    String id = "", base = "", text = "";
    long updatedAt;
    int attempts;
    boolean conflict;

    Item() {}

    Item(String id, String base, String text, long updatedAt) {
      this.id = id == null ? "" : id;
      this.base = base == null ? "" : base;
      this.text = text == null ? "" : text;
      this.updatedAt = updatedAt;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("id", id)
          .put("base", base)
          .put("text", text)
          .put("updatedAt", updatedAt)
          .put("attempts", attempts)
          .put("conflict", conflict);
    }

    static Item from(JSONObject o) {
      Item it =
          new Item(
              o.optString("id", ""),
              o.optString("base", ""),
              o.optString("text", ""),
              o.optLong("updatedAt", 0));
      it.attempts = o.optInt("attempts", 0);
      it.conflict = o.optBoolean("conflict", false);
      return it;
    }
  }

  static String encode(List<Item> items) {
    if (items == null) return "";
    try {
      JSONArray array = new JSONArray();
      for (Item item : items) if (item != null && !item.id.isEmpty()) array.put(item.json());
      return new JSONObject().put("version", VERSION).put("items", array).toString();
    } catch (JSONException e) {
      return "";
    }
  }

  static List<Item> decode(String body) {
    List<Item> items = new ArrayList<>();
    if (body == null || body.isEmpty()) return items;
    try {
      JSONObject root = new JSONObject(body);
      if (root.optInt("version", 0) != VERSION) return items;
      JSONArray array = root.optJSONArray("items");
      if (array == null) return items;
      for (int i = 0; i < array.length(); i++) {
        JSONObject o = array.optJSONObject(i);
        if (o == null) continue;
        Item item = Item.from(o);
        if (item.id.isEmpty() || item.text.isEmpty()) continue;
        items.add(item);
      }
    } catch (Exception e) {
      items.clear();
    }
    return items;
  }

  static List<Item> load(File file) {
    if (file == null || !file.isFile()) return new ArrayList<>();
    try {
      String body = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
      return decode(body);
    } catch (Exception e) {
      return new ArrayList<>();
    }
  }

  // Writes a temp sibling and moves it over the target so a crash never leaves a half file.
  static boolean save(File file, List<Item> items) {
    if (file == null || items == null) return false;
    String body = encode(items);
    if (body.isEmpty()) return false;
    File dir = file.getParentFile();
    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
    File tmp = new File(dir, file.getName() + ".tmp");
    try {
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        out.write(body.getBytes(StandardCharsets.UTF_8));
        out.getFD().sync();
      }
      try {
        Files.move(
            tmp.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException atomicUnsupported) {
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
      }
      return true;
    } catch (Exception e) {
      tmp.delete();
      return false;
    }
  }

  static Item find(List<Item> items, String id) {
    if (items == null || id == null) return null;
    for (Item item : items) if (id.equals(item.id)) return item;
    return null;
  }

  // Records a local edit. base is the remote text the edit started from and is kept across
  // repeated local edits so the background upload can detect a conflicting remote change.
  static List<Item> put(List<Item> items, String id, String base, String text) {
    List<Item> out = new ArrayList<>();
    if (items != null)
      for (Item item : items) {
        Item copy = new Item(item.id, item.base, item.text, item.updatedAt);
        copy.attempts = item.attempts;
        copy.conflict = item.conflict;
        out.add(copy);
      }
    if (id == null || id.isEmpty() || text == null) return out;
    String safeBase = base == null ? "" : base;
    Item old = find(out, id);
    if (text.equals(old != null ? old.base : safeBase)) {
      if (old != null) out.remove(old);
      return out;
    }
    if (old != null) {
      old.text = text;
      old.updatedAt = System.currentTimeMillis();
      old.attempts = 0;
      old.conflict = false;
    } else {
      out.add(new Item(id, safeBase, text, System.currentTimeMillis()));
    }
    return out;
  }

  // 업로드 B가 검증된 뒤 남아 있는 더 새로운 편집 C의 기준 원문을 B로 옮긴다.
  // 이렇게 해야 다음 업로드가 Drive의 B와 기존 기준 A를 비교해 충돌하는 일이 없다.
  static List<Item> rebase(List<Item> items, String id, String uploaded) {
    List<Item> out = new ArrayList<>();
    if (items == null) return out;
    for (Item item : items) {
      Item copy = new Item(item.id, item.base, item.text, item.updatedAt);
      copy.attempts = item.attempts;
      copy.conflict = item.conflict;
      if (id != null && id.equals(copy.id) && uploaded != null && !uploaded.equals(copy.text)) {
        copy.base = uploaded;
        copy.conflict = false;
      }
      out.add(copy);
    }
    return out;
  }

  // Drive 원문이 다른 곳에서 바뀌어 자동 저장하지 못한 항목에 충돌 표시를 남긴다.
  static List<Item> conflict(List<Item> items, String id) {
    if (items != null && id != null)
      for (Item item : items) if (id.equals(item.id)) item.conflict = true;
    return items;
  }

  // Clears the marker only when the stored text is the one that was just uploaded.
  static List<Item> remove(List<Item> items, String id, String uploaded) {
    List<Item> out = new ArrayList<>();
    if (items != null)
      for (Item item : items) {
        if (id != null && id.equals(item.id) && (uploaded == null || uploaded.equals(item.text)))
          continue;
        out.add(item);
      }
    return out;
  }

  static List<Item> fail(List<Item> items, String id) {
    if (items != null && id != null)
      for (Item item : items) if (id.equals(item.id)) item.attempts++;
    return items;
  }
}

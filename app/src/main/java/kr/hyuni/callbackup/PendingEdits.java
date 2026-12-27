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
    // Last request recorded before network I/O. text always holds the latest user intent.
    String sending = "";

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
          .put("conflict", conflict)
          .put("sending", sending);
    }

    static Item from(JSONObject o) {
      Item it =
          new Item(
              o.optString("id", ""),
              o.optString("base", ""),
              o.optString("text", ""),
              o.optLong("updatedAt", 0));
      it.sending = o.optString("sending", "");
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
    try {
      return parse(body);
    } catch (Exception invalid) {
      return new ArrayList<>();
    }
  }

  private static List<Item> parse(String body) throws Exception {
    JSONTokener tokens = new JSONTokener(body);
    JSONObject root = new JSONObject(tokens);
    if (tokens.nextClean() != 0) throw new IOException("queue trailing data");
    if (root.getInt("version") != VERSION) throw new IOException("queue version");
    JSONArray array = root.getJSONArray("items");
    List<Item> items = new ArrayList<>();
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < array.length(); i++) {
      JSONObject o = array.getJSONObject(i);
      if (!(o.get("id") instanceof String) || !(o.get("base") instanceof String)
          || !(o.get("text") instanceof String) || (o.has("sending") && !(o.get("sending") instanceof String)))
        throw new IOException("queue fields");
      Item item = Item.from(o);
      if (item.id.trim().isEmpty() || !ids.add(item.id))
        throw new IOException("queue entry");
      items.add(item);
    }
    return items;
  }

  // Only a confirmed missing file is an empty queue. Never repair by overwriting.
  static List<Item> checked(File file) throws IOException {
    if (file == null) throw new IOException("queue path");
    if (Files.notExists(file.toPath())) return new ArrayList<>();
    try {
      return parse(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(Files.readAllBytes(file.toPath()))).toString());
    } catch (Exception error) {
      try {
        File recovery = new File(file.getParentFile(), file.getName() + ".recovery");
        if (file.isFile() && !recovery.exists()) Files.copy(file.toPath(), recovery.toPath());
      } catch (Exception ignored) {
        // The original remains untouched even when storage is full.
      }
      throw new IOException("queue unreadable", error);
    }
  }

  // Read-only views can still show the remote transcript. All writes require checked().
  static List<Item> load(File file) {
    try {
      return checked(file);
    } catch (IOException error) {
      return new ArrayList<>();
    }
  }

  static boolean reconcile(List<Item> items, String id, String remote) throws IOException {
    Item local = find(items, id);
    if (local == null) return false;
    if (remote.equals(local.text)) {
      items.remove(local);
      return false;
    }
    if (!remote.equals(local.base) && (local.sending.isEmpty() || !remote.equals(local.sending)))
      throw new IOException("conflict");
    local.base = remote;
    local.sending = "";
    local.conflict = false;
    return true;
  }

  // Writes a temp sibling and moves it over the target so a crash never leaves a half file.
  static boolean save(File file, List<Item> items) {
    if (file == null || items == null) return false;
    try {
      checked(file);
    } catch (IOException error) {
      return false;
    }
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
        copy.sending = item.sending;
        out.add(copy);
      }
    if (id == null || id.isEmpty() || text == null) return out;
    String safeBase = base == null ? "" : base;
    Item old = find(out, id);
    if ((old == null || old.sending.isEmpty()) && text.equals(old != null ? old.base : safeBase)) {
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
      copy.sending = item.sending;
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

  static boolean resolve(List<Item> items, Item snapshot, String remote, boolean keepEdit) {
    Item current = find(items, snapshot.id);
    if (current == null || !current.conflict || remote == null || !current.base.equals(snapshot.base)
        || !current.text.equals(snapshot.text) || current.updatedAt != snapshot.updatedAt) return false;
    if (!keepEdit || remote.equals(current.text)) items.remove(current);
    else {
      current.base = remote;
      current.conflict = false;
      current.sending = "";
      current.attempts = 0;
      current.updatedAt = System.currentTimeMillis();
    }
    return true;
  }
}

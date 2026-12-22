package kr.hyuni.callbackup;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import org.json.*;

// Serializes the inbox call list so the app can show it instantly before Drive answers.
// Kept free of Android imports so the host unit tests can exercise it directly.
final class InboxCache {
  static final int VERSION = 1;
  private static final java.util.concurrent.ConcurrentHashMap<String, Object> LOCKS =
      new java.util.concurrent.ConcurrentHashMap<>();

  private static Object lockFor(File file) {
    return LOCKS.computeIfAbsent(file.getAbsolutePath(), k -> new Object());
  }

  static final class Item {
    String id = "", name = "", title = "", audio = "", version = "", preview = "", summary = "";
    long size, date, modified;

    Item() {}

    Item(
        String id,
        String name,
        String title,
        String audio,
        long size,
        String version,
        long date,
        String preview) {
      this(id, name, title, audio, size, version, date, preview, 0, "");
    }

    Item(
        String id,
        String name,
        String title,
        String audio,
        long size,
        String version,
        long date,
        String preview,
        long modified,
        String summary) {
      this.id = id == null ? "" : id;
      this.name = name == null ? "" : name;
      this.title = title == null ? "" : title;
      this.audio = audio == null ? "" : audio;
      this.size = size;
      this.version = version == null ? "" : version;
      this.date = date;
      this.preview = preview == null ? "" : preview;
      this.modified = modified;
      this.summary = summary == null ? "" : summary;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("id", id)
          .put("name", name)
          .put("title", title)
          .put("audio", audio)
          .put("size", size)
          .put("version", version)
          .put("date", date)
          .put("preview", preview)
          .put("modified", modified)
          .put("summary", summary);
    }

    static Item from(JSONObject o) {
      return new Item(
          o.optString("id", ""),
          o.optString("name", ""),
          o.optString("title", ""),
          o.optString("audio", ""),
          o.optLong("size", 0),
          o.optString("version", ""),
          o.optLong("date", 0),
          o.optString("preview", ""),
          o.optLong("modified", 0),
          o.optString("summary", ""));
    }
  }

  // A cached summary stays valid while the Drive .txt has the same modifiedTime (or, for old
  // cache rows without modifiedTime, the same content checksum). No .txt download is needed.
  static boolean reuseSummary(Item old, String version, long modified) {
    if (old == null) return false;
    boolean previewOk =
        old.preview != null && !old.preview.isEmpty() && !old.preview.startsWith("미리보기 실패");
    if (!previewOk) return false;
    if (old.modified > 0 && modified > 0) return old.modified == modified;
    return !old.version.isEmpty() && old.version.equals(version == null ? "" : version);
  }

  static String encode(String owner, List<Item> items) {
    if (items == null) return "";
    try {
      JSONArray array = new JSONArray();
      for (Item item : items) if (item != null) array.put(item.json());
      return new JSONObject()
          .put("version", VERSION)
          .put("owner", owner == null ? "" : owner)
          .put("savedAt", System.currentTimeMillis())
          .put("items", array)
          .toString();
    } catch (JSONException e) {
      return "";
    }
  }

  static List<Item> decode(String body, String owner) {
    List<Item> items = new ArrayList<>();
    if (body == null || body.isEmpty()) return items;
    try {
      JSONObject root = new JSONObject(body);
      if (root.optInt("version", 0) != VERSION) return items;
      String expected = owner == null ? "" : owner;
      if (!expected.equals(root.optString("owner", ""))) return items;
      JSONArray array = root.optJSONArray("items");
      if (array == null) return items;
      for (int i = 0; i < array.length(); i++) {
        JSONObject o = array.optJSONObject(i);
        if (o == null) continue;
        Item item = Item.from(o);
        if (item.id.isEmpty() || item.name.isEmpty()) continue;
        items.add(item);
      }
    } catch (Exception e) {
      items.clear();
    }
    return items;
  }

  // Writes a unique temp sibling under a per-file lock and moves it over the target so
  // concurrent list sync / room edit / background correction never clobber each other.
  static boolean save(File file, String owner, List<Item> items) {
    if (file == null || items == null) return false;
    String body = encode(owner, items);
    if (body.isEmpty()) return false;
    synchronized (lockFor(file)) {
      File dir = file.getParentFile();
      if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
      File tmp = null;
      try {
        tmp = File.createTempFile(file.getName() + ".", ".tmp", dir);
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
        tmp = null;
        return true;
      } catch (Exception e) {
        return false;
      } finally {
        if (tmp != null) tmp.delete();
      }
    }
  }

  // Updates one cached item's content version and preview (e.g. after a speaker flip) in place.
  static boolean update(File file, String owner, String id, String version, String preview) {
    return update(file, owner, id, version, 0, "", preview);
  }

  // Updates version, modifiedTime, summary and preview after a local edit or re-transcription.
  // Read-modify-write runs under the same lock as save() so a stale list cannot win.
  static boolean update(
      File file, String owner, String id, String version, long modified, String summary, String preview) {
    if (file == null || id == null || id.isEmpty()) return false;
    synchronized (lockFor(file)) {
      List<Item> items = load(file, owner);
      boolean found = false;
      for (Item item : items) {
        if (id.equals(item.id)) {
          item.version = version == null ? "" : version;
          item.preview = preview == null ? "" : preview;
          if (modified > 0) item.modified = modified;
          if (summary != null && !summary.isEmpty()) item.summary = summary;
          found = true;
        }
      }
      return found && save(file, owner, items);
    }
  }

  static List<Item> load(File file, String owner) {
    if (file == null || !file.isFile()) return new ArrayList<>();
    try {
      String body = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
      return decode(body, owner);
    } catch (Exception e) {
      return new ArrayList<>();
    }
  }
}

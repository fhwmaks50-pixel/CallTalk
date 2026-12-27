package kr.hyuni.callbackup;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.regex.*;
import org.json.*;

// 사용자 확인이 필요한 AI 교정 제안을 앱 저장소의 작은 JSON 파일에 모아 둔다. 순수 자바.
final class ContextPending {
  static final String FILE = "context_pending.json";
  static final int MAX = 60;
  // add/remove/removeCall/prune 의 읽기-수정-쓰기를 한 파일에서 한 번에 하나씩만 돌린다.
  private static final Object LOCK = new Object();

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
    File tmp = null;
    try {
      JSONArray arr = new JSONArray();
      List<Item> list = items == null ? Collections.emptyList() : items;
      for (Item it : list) arr.put(it.json());
      String body = new JSONObject().put("version", 1).put("items", arr).toString();
      File dir = f.getAbsoluteFile().getParentFile();
      if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
      // 동시에 여러 스레드가 저장해도 서로 같은 임시 파일을 덮어쓰지 않게 고유 이름을 쓴다.
      tmp = File.createTempFile(f.getName() + ".", ".tmp", dir);
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        out.write(body.getBytes(StandardCharsets.UTF_8));
        out.getFD().sync();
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
      tmp = null;
      return true;
    } catch (Exception e) {
      return false;
    } finally {
      if (tmp != null) tmp.delete();
    }
  }

  static boolean add(File f, String id, String title, List<ContextCorrect.Change> changes, long at) {
    if (f == null || id == null || id.isEmpty() || changes == null || changes.isEmpty()) return false;
    synchronized (LOCK) {
      List<Item> items = load(f);
      if (LocalStore.isLocal(id) && LocalStore.tombstone(f.getParentFile(), id).exists()) return false;
      for (ContextCorrect.Change c : changes) {
        boolean duplicate = false;
        for (Item old : items)
          if (old.id.equals(id) && old.before.equals(c.before)) duplicate = true;
        if (!duplicate) items.add(new Item(id, title, c.before, c.after, c.reason, at));
      }
      while (items.size() > MAX) items.remove(0);
      return save(f, items);
    }
  }

  static List<Item> forCall(File f, String id) {
    List<Item> out = new ArrayList<>();
    if (id == null) return out;
    for (Item it : load(f)) if (it.id.equals(id)) out.add(it);
    return out;
  }

  static boolean remove(File f, String id, String before) {
    synchronized (LOCK) {
      List<Item> items = load(f);
      boolean changed = items.removeIf(it -> it.id.equals(id) && it.before.equals(before));
      return changed && save(f, items);
    }
  }

  static boolean removeCall(File f, String id) {
    synchronized (LOCK) {
      List<Item> items = load(f);
      boolean changed = items.removeIf(it -> it.id.equals(id));
      return changed && save(f, items);
    }
  }

  // 현재 전사문 본문에 더 이상 없는 제안(원문이 바뀌어 적용할 수 없게 된 항목)을 정리한다.
  static boolean prune(File f, String id, String raw) {
    if (f == null || id == null || raw == null) return false;
    synchronized (LOCK) {
      List<Item> items = load(f);
      if (items.isEmpty()) return false;
      int bodyStart = Transcript.headerEnd(raw);
      if (bodyStart < 0) bodyStart = 0;
      String body = raw.substring(Math.min(bodyStart, raw.length()));
      boolean changed = items.removeIf(it -> it.id.equals(id) && !body.contains(it.before));
      return changed && save(f, items);
    }
  }

  // ── 제안 미리듣기용 시각 파싱 (순수 자바) ──
  // 제안 원문에는 보통 "[00:07] 나: 따리 누를게?"처럼 대화 줄의 시각 표기가 앞에 붙어 있다.
  // [MM:SS] 또는 [HH:MM:SS]를 밀리초로 읽고, 표기가 없으면 -1.
  static final Pattern TIMESTAMP = Pattern.compile("\\[(\\d{1,5}):([0-5]\\d)(?::([0-5]\\d))?\\]");

  static long timestampMs(String text) {
    if (text == null || text.isEmpty()) return -1;
    Matcher m = TIMESTAMP.matcher(text);
    if (!m.find()) return -1;
    long a = Long.parseLong(m.group(1));
    long b = Long.parseLong(m.group(2));
    if (m.group(3) != null) return (a * 3600 + b * 60 + Long.parseLong(m.group(3))) * 1000L;
    return (a * 60 + b) * 1000L;
  }

  // 원문(before)의 시각. before에 시각이 없거나 못 찾으면 after에서 찾는다. 둘 다 없으면 -1.
  static long timestampMs(String before, String after) {
    long ms = timestampMs(before);
    return ms >= 0 ? ms : timestampMs(after);
  }

  // 미리듣기 시작 위치: 제안 시각의 1초 앞. 시각 표기가 없으면 -1(버튼 숨김).
  static long previewStartMs(String before, String after) {
    long ms = timestampMs(before, after);
    return ms < 0 ? -1 : Math.max(0, ms - 1000);
  }

  // 미리듣기 버튼 문구("▶ 00:07 듣기"). 시각 표기가 없으면 null.
  static String previewButtonText(String before, String after) {
    long ms = timestampMs(before, after);
    return ms < 0 ? null : "▶ " + Transcript.clock(ms) + " 듣기";
  }
}

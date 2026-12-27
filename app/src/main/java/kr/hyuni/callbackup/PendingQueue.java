package kr.hyuni.callbackup;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

// App-storage side of the pending-edit queue. Room edits call mark() immediately (0 ms), and
// leaving the room calls flush() to start a quiet background upload through PendingSync.
// The queue file is per Google account so one account never uploads another account's edits.
final class PendingQueue {
  static final String FILE = "pending_edits.json";

  static String accountTag(String owner) {
    String o = owner == null ? "" : owner.trim().toLowerCase(Locale.ROOT);
    if (o.isEmpty()) return "";
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(o.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < 6; i++) sb.append(Integer.toHexString((d[i] & 255) + 256).substring(1));
      return sb.toString();
    } catch (Exception e) {
      return Integer.toHexString(o.hashCode());
    }
  }

  static File file(Context c) {
    return file(c, currentOwner(c));
  }

  static File file(Context c, String owner) {
    String tag = accountTag(owner);
    if (tag.isEmpty()) return new File(c.getFilesDir(), FILE);
    return new File(c.getFilesDir(), "pending_edits_" + tag + ".json");
  }

  private static String currentOwner(Context c) {
    try {
      return new Vault(c).owner();
    } catch (Exception e) {
      return "";
    }
  }

  static synchronized boolean mark(Context c, String id, String base, String text) {
    return mark(c, currentOwner(c), id, base, text);
  }

  static synchronized boolean mark(Context c, String owner, String id, String base, String text) {
    if (c == null || id == null || id.isEmpty()) return false;
    try {
      File f = file(c, owner);
      List<PendingEdits.Item> items = PendingEdits.checked(f);
      PendingEdits.Item old = PendingEdits.find(items, id);
      if (old != null && old.conflict) return false;
      items = PendingEdits.put(items, id, base, text);
      return PendingEdits.save(f, items);
    } catch (Exception e) {
      return false;
    }
  }

  static synchronized PendingEdits.Item find(Context c, String id) {
    return find(c, currentOwner(c), id);
  }

  static synchronized PendingEdits.Item find(Context c, String owner, String id) {
    return PendingEdits.find(PendingEdits.load(file(c, owner)), id);
  }

  static synchronized Map<String, PendingEdits.Item> map(Context c) {
    return map(c, currentOwner(c));
  }

  static synchronized Map<String, PendingEdits.Item> map(Context c, String owner) {
    Map<String, PendingEdits.Item> out = new HashMap<>();
    for (PendingEdits.Item item : PendingEdits.load(file(c, owner))) out.put(item.id, item);
    return out;
  }

  // 통화 삭제 시 그 통화의 대기 편집을 지운다(지운 항목이 있으면 true).
  static synchronized boolean remove(Context c, String owner, String id) {
    if (c == null || id == null || id.isEmpty()) return false;
    try {
      File f = file(c, owner);
      List<PendingEdits.Item> items = PendingEdits.checked(f);
      List<PendingEdits.Item> kept = new ArrayList<>();
      boolean removed = false;
      for (PendingEdits.Item item : items) {
        if (id.equals(item.id)) {
          removed = true;
          continue;
        }
        kept.add(item);
      }
      return removed && PendingEdits.save(f, kept);
    } catch (Exception e) {
      return false;
    }
  }

  static synchronized List<PendingEdits.Item> load(Context c) {
    return PendingEdits.load(file(c));
  }

  static synchronized List<PendingEdits.Item> load(Context c, String owner) {
    return PendingEdits.load(file(c, owner));
  }

  static synchronized boolean save(Context c, List<PendingEdits.Item> items) {
    return PendingEdits.save(file(c), items);
  }

  static synchronized boolean save(Context c, String owner, List<PendingEdits.Item> items) {
    return PendingEdits.save(file(c, owner), items);
  }

  static synchronized boolean empty(Context c) {
    return empty(c, currentOwner(c));
  }

  static synchronized boolean empty(Context c, String owner) {
    try { return PendingEdits.checked(file(c, owner)).isEmpty(); }
    catch (java.io.IOException unreadable) { return false; }
  }

  // Starts the background upload only when something is waiting; safe to call on every pause.
  static void flush(Context c) {
    if (c == null) return;
    try {
      if (empty(c)) return;
      PendingSync.enqueue(c.getApplicationContext());
    } catch (Exception ignored) {
    }
  }

  static void flush(Context c, String owner) {
    if (c == null) return;
    try {
      if (empty(c, owner)) return;
      PendingSync.enqueue(c.getApplicationContext());
    } catch (Exception ignored) {
    }
  }

  // 읽지 못한 대기열에도 미동기화 편집이 있을 수 있다. 자동 덮어쓰기를 차단한다.
  static synchronized boolean blocksWrite(Context c, String owner, String id) {
    try {
      return PendingEdits.find(PendingEdits.checked(file(c, owner)), id) != null;
    } catch (java.io.IOException unreadable) {
      return true;
    }
  }

  static synchronized boolean resolve(Context c, String owner, PendingEdits.Item snapshot,
      String remote, boolean keepEdit) {
    try {
      if (!owner.equals(currentOwner(c))) return false;
      File file = file(c, owner);
      List<PendingEdits.Item> items = PendingEdits.checked(file);
      return PendingEdits.resolve(items, snapshot, remote, keepEdit) && PendingEdits.save(file, items);
    } catch (Exception failure) { return false; }
  }
}

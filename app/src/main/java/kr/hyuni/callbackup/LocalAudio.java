package kr.hyuni.callbackup;

import android.content.Context;
import android.database.Cursor;
import android.provider.MediaStore;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

// Finds the original recording still on the phone so RoomActivity plays the local file first
// and only falls back to Google Drive streaming when the local copy is gone.
final class LocalAudio {
  static File find(Context c, Vault v, String name) {
    return find(c, v, name, -1);
  }

  // expectedSize > 0 이면 같은 이름 후보 중 크기가 같은 파일만 남긴다.
  // 후보가 여럿이면(다른 폴더의 동명 녹음) 자동 연결하지 않고 null 을 돌려준다.
  static File find(Context c, Vault v, String name, long expectedSize) {
    if (name == null || name.trim().isEmpty()) return null;
    String target = name.trim();
    List<File> found = new ArrayList<>();
    queryMedia(c, target, found);
    if (found.isEmpty() && v != null) {
      try {
        for (String root : v.roots()) {
          collect(new File(root), target, 4, found);
        }
      } catch (Exception ignored) {
      }
    }
    return choose(found, expectedSize);
  }

  static File choose(List<File> candidates, long expectedSize) {
    if (candidates == null || candidates.isEmpty()) return null;
    List<File> pool = new ArrayList<>();
    if (expectedSize > 0) {
      for (File f : candidates) if (f.length() == expectedSize) pool.add(f);
      if (pool.isEmpty()) return null;
    } else {
      pool.addAll(candidates);
    }
    String only = null;
    for (File f : pool) {
      String path;
      try {
        path = f.getCanonicalPath();
      } catch (Exception e) {
        path = f.getAbsolutePath();
      }
      if (only == null) only = path;
      else if (!only.equals(path)) return null;
    }
    return only == null ? null : new File(only);
  }

  static void queryMedia(Context c, String name, List<File> out) {
    if (c == null) return;
    try (Cursor cur =
        c.getContentResolver()
            .query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[] {MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DISPLAY_NAME},
                MediaStore.Audio.Media.DISPLAY_NAME + "=?",
                new String[] {name},
                null)) {
      if (cur == null) return;
      while (cur.moveToNext()) {
        String path = cur.getString(0);
        if (path == null) continue;
        File f = new File(path);
        if (f.isFile() && f.canRead() && !out.contains(f)) out.add(f);
      }
    } catch (Exception ignored) {
    }
  }

  static void collect(File dir, String name, int depth, List<File> out) {
    if (dir == null || depth < 0 || !dir.isDirectory() || !dir.canRead()) return;
    File[] children = dir.listFiles();
    if (children == null) return;
    for (File f : children) {
      String n = f.getName();
      if (n.startsWith(".")) continue;
      if (f.isFile() && sameName(n, name) && f.canRead() && !out.contains(f)) out.add(f);
    }
    if (depth == 0) return;
    for (File f : children) {
      if (f.isDirectory() && !f.getName().startsWith(".") && !isMediaDir(f.getName())) {
        collect(f, name, depth - 1, out);
      }
    }
  }

  static boolean isMediaDir(String name) {
    String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
    return n.equals("music") || n.equals("notifications") || n.equals("ringtones")
        || n.equals("alarms") || n.equals("podcasts") || n.equals("movies") || n.equals("dcim")
        || n.equals("pictures");
  }

  static boolean sameName(String a, String b) {
    if (a == null || b == null) return false;
    String x = a.trim(), y = b.trim();
    if (x.equalsIgnoreCase(y)) return true;
    return Transcript.stem(x).equalsIgnoreCase(Transcript.stem(y));
  }

  static String stripExt(String s) {
    return s.replaceFirst("(?i)\\.(m4a|mp3|mp4|aac|amr|wav|ogg|opus|flac|3gp|3ga|awb|mpeg|mpga)$", "");
  }

  static boolean matches(String wantedId, String ledgerId, String localHash, String remoteHash, String receiptHash) {
    if (wantedId == null || wantedId.isEmpty() || !TranscriptStore.validVersion(localHash)) return false;
    if (remoteHash != null && !remoteHash.isEmpty()) return localHash.equalsIgnoreCase(remoteHash);
    return wantedId.equals(ledgerId) && localHash.equalsIgnoreCase(receiptHash);
  }

  static File verified(Context c, Vault v, String owner, String audioId, String name, long size, String digest) {
    if (size <= 0 || owner == null || !owner.equals(v.owner())) return null;
    File file = find(c, v, name, size);
    if (file == null) return null;
    String k = Vault.key(owner, file, file.length(), file.lastModified());
    android.content.SharedPreferences ledger = v.ledger(k);
    try {
      return matches(audioId, ledger.getString("id" + k, ""), Vault.hash(file), digest,
          ledger.getString("digest" + k, "")) ? file : null;
    } catch (Exception unavailable) { return null; }
  }
}

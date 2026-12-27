package kr.hyuni.callbackup;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// 백업 없이 로컬로만 쓸 때 앱 내부 저장소에 대화 정리본(.txt)을 보관한다.
// Drive와 같은 형식('요약:' + '----' + '[MM:SS] 화자:')을 쓰고, id는 녹음 파일 경로로 만든다.
final class LocalStore {
  static final String PREFIX = "local:";

  // 같은 파일에 대한 저장은 한 번에 하나씩만 진행한다(읽기-쓰기 경합 방지).
  private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<>();

  static boolean isLocal(String id) {
    return id != null && id.startsWith(PREFIX);
  }

  static File dir(Context c) {
    return new File(c.getFilesDir(), "local_transcripts");
  }

  static String hex(byte[] b) {
    StringBuilder s = new StringBuilder();
    for (byte x : b) s.append(Integer.toHexString((x & 255) + 256).substring(1));
    return s.toString();
  }

  // 녹음 파일의 절대 경로로 안정적인 id를 만든다(같은 파일이면 앱을 다시 깔아도 같은 id).
  static String idFor(File audio) {
    if (audio == null) return PREFIX;
    try {
      String path = audio.getCanonicalPath();
      String h = hex(MessageDigest.getInstance("SHA-256").digest(path.getBytes(StandardCharsets.UTF_8)));
      return PREFIX + h.substring(0, 20);
    } catch (Exception e) {
      return PREFIX + Integer.toHexString(audio.getAbsolutePath().hashCode());
    }
  }

  // 파일 내용 지문(첫 64KB)과 크기·수정시각. 같은 경로에 다른 녹음이 들어오면 지문이 달라진다.
  static String signature(File f) {
    if (f == null || !f.isFile()) return "";
    try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
      byte[] buf = new byte[65536];
      int n = 0;
      try {
        n = in.read(buf);
      } catch (IOException ignored) {
      }
      byte[] head = java.util.Arrays.copyOf(buf, Math.max(0, n));
      String h = hex(MessageDigest.getInstance("SHA-256").digest(head));
      return f.length() + ":" + f.lastModified() + ":" + h.substring(0, 16);
    } catch (Exception e) {
      return "";
    }
  }

  // 같은 경로·다른 내용이면 새 id를 만든다(이전 사람의 대화가 새 녹음에 붙지 않게).
  static String versionedId(File f, String sig) {
    try {
      String key = f.getCanonicalPath() + "\n" + (sig == null ? "" : sig);
      String h = hex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
      return PREFIX + h.substring(0, 20);
    } catch (Exception e) {
      return PREFIX + Integer.toHexString((f.getAbsolutePath() + (sig == null ? "" : sig)).hashCode());
    }
  }

  static synchronized java.util.Map<String, String> loadMeta(Context c) {
    java.util.Map<String, String> out = new java.util.HashMap<>();
    if (c == null) return out;
    File f = new File(c.getFilesDir(), "local_meta.json");
    if (!f.isFile()) return out;
    try {
      org.json.JSONObject root =
          new org.json.JSONObject(
              new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
      java.util.Iterator<String> it = root.keys();
      while (it.hasNext()) {
        String k = it.next();
        out.put(k, root.optString(k, ""));
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static synchronized boolean saveMeta(Context c, java.util.Map<String, String> meta) {
    if (c == null || meta == null) return false;
    File f = new File(c.getFilesDir(), "local_meta.json");
    Object lock = LOCKS.computeIfAbsent(f.getAbsolutePath(), k -> new Object());
    synchronized (lock) {
      File tmp = null;
      try {
        org.json.JSONObject root = new org.json.JSONObject();
        for (java.util.Map.Entry<String, String> e : meta.entrySet())
          root.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
        tmp = File.createTempFile(f.getName() + ".", ".tmp", dir);
        try (FileOutputStream out = new FileOutputStream(tmp)) {
          out.write(root.toString().getBytes(StandardCharsets.UTF_8));
          out.getFD().sync();
        }
        try {
          Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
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
  }

  // 녹음 파일의 id를 정한다. 같은 id에 다른 내용(지문 변경)이 들어왔으면 새 id로 분리한다.
  static String resolveId(Context c, File f, java.util.Map<String, String> meta, boolean[] dirty) {
    String base = idFor(f);
    String sig = signature(f);
    if (meta == null || sig.isEmpty()) return base;
    String old = meta.get(base);
    if (old == null || old.equals(sig)) {
      if (old == null) {
        meta.put(base, sig);
        if (dirty != null) dirty[0] = true;
      }
      return base;
    }
    String alt = versionedId(f, sig);
    if (!meta.containsKey(alt)) {
      meta.put(alt, sig);
      if (dirty != null) dirty[0] = true;
    }
    return alt;
  }

  static File fileFor(Context c, String id) {
    if (!isLocal(id)) return null;
    String hex = id.substring(PREFIX.length()).replaceAll("[^a-fA-F0-9]", "");
    if (hex.isEmpty()) return null;
    return new File(dir(c), hex + ".txt");
  }

  static String read(Context c, String id) {
    File f = fileFor(c, id);
    if (f == null || !f.isFile()) return "";
    try {
      return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    } catch (Exception e) {
      return "";
    }
  }

  static synchronized boolean save(Context c, String id, String raw) {
    if (deleted(c, id)) return false;
    return saveFile(fileFor(c, id), raw);
  }

  // 파일 하나에 대한 저장을 직렬화하고, 고유한 임시 파일에 다 쓴 뒤 원자적으로 바꿔 끼운다.
  // 동시에 여러 저장이 들어와도 서로의 임시 파일이나 결과를 덮어쓰지 않는다.
  static boolean saveFile(File f, String raw) {
    if (f == null) return false;
    Object lock = LOCKS.computeIfAbsent(f.getAbsolutePath(), k -> new Object());
    synchronized (lock) {
      return writeLocked(f, raw);
    }
  }

  private static boolean writeLocked(File f, String raw) {
    File d = f.getParentFile();
    if (d != null && !d.isDirectory() && !d.mkdirs()) return false;
    File tmp = null;
    try {
      tmp = File.createTempFile(f.getName() + ".", ".tmp", d);
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        out.write((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8));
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

  // 최신 내용 확인과 저장을 한 잠금 안에서 처리한다. 그 사이 사용자가 고쳤으면 저장하지 않는다.
  static boolean saveIfUnchanged(Context c, String id, String expectedRaw, String nextRaw) {
    if (!isLocal(id)) return false;
    return saveIfUnchanged(fileFor(c, id), tombstone(c.getFilesDir(), id), expectedRaw, nextRaw);
  }

  static synchronized boolean saveIfUnchanged(File f, File marker, String expectedRaw, String nextRaw) {
    if (f == null || !Files.notExists(marker.toPath())) return false;
    Object lock = LOCKS.computeIfAbsent(f.getAbsolutePath(), k -> new Object());
    synchronized (lock) {
      String current = "";
      if (f.isFile()) {
        try {
          current = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
          return false;
        }
      }
      if (!current.equals(expectedRaw == null ? "" : expectedRaw)) return false;
      return writeLocked(f, nextRaw);
    }
  }

  static boolean isAudioName(String name) {
    if (name == null) return false;
    String lower = name.toLowerCase(Locale.ROOT);
    int dot = lower.lastIndexOf('.');
    if (dot < 0) return false;
    String ext = lower.substring(dot + 1);
    switch (ext) {
      case "m4a":
      case "mp3":
      case "mp4":
      case "aac":
      case "amr":
      case "wav":
      case "ogg":
      case "opus":
      case "flac":
      case "3gp":
      case "3ga":
      case "webm":
      case "awb":
      case "mpeg":
      case "mpga":
        return true;
      default:
        return false;
    }
  }

  // 폰에 남아 있는 녹음 파일을 대화 목록 항목으로 만든다. 정리본이 있으면 요약을 같이 싣는다.
  // 원본 녹음이 사라졌지만 앱에 정리본(.txt)이 남아 있는 통화도 함께 보여 준다.
  static List<InboxCache.Item> items(Context c, Vault v) {
    List<InboxCache.Item> out = new ArrayList<>();
    if (c == null || v == null) return out;
    List<File> files;
    try {
      files = v.files();
    } catch (Exception e) {
      files = new ArrayList<>();
    }
    Set<String> matched = new HashSet<>();
    java.util.Map<String, String> meta = loadMeta(c);
    boolean[] metaDirty = {false};
    // 앱 '녹음' 탭에서 따로 보여 주는 현장 녹음은 통화녹음 목록에 겹쳐 넣지 않는다.
    Set<String> recordedPaths;
    try { recordedPaths = Recordings.recordedPaths(c); }
    catch (IllegalStateException unavailable) { return out; }
    Set<String> recordedIds = Recordings.recordedIds(c);
    for (File f : files) {
      if (f == null || !f.isFile() || !isAudioName(f.getName())) continue;
      String canon;
      try {
        canon = f.getCanonicalPath();
      } catch (Exception e) {
        canon = f.getAbsolutePath();
      }
      if (recordedPaths.contains(canon)) continue;
      String name = f.getName();
      String id = freshId(c, f, resolveId(c, f, meta, metaDirty));
      matched.add(id.substring(PREFIX.length()).toLowerCase(Locale.ROOT));
      String text = read(c, id);
      String preview, summary, version = "";
      if (text.trim().isEmpty()) {
        preview = "대화 정리 전 · 눌러서 정리해요";
        summary = "";
      } else {
        Transcript parsed = new Transcript(text);
        summary = parsed.summary == null ? "" : parsed.summary;
        preview = Transcript.preview(text, name);
        if (preview.isEmpty()) preview = "빈 대화";
        version = hashText(text);
      }
      long date = Transcript.date(name, f.lastModified());
      out.add(
          new InboxCache.Item(
              id,
              name,
              Transcript.contact(name),
              f.getAbsolutePath(),
              f.length(),
              version,
              date,
              preview,
              f.lastModified(),
              summary));
    }
    if (metaDirty[0]) saveMeta(c, meta);
    File d = dir(c);
    File[] saved = d == null || !d.isDirectory() ? null : d.listFiles();
    if (saved != null) {
      for (File tf : saved) {
        if (tf == null || !tf.isFile()) continue;
        String n = tf.getName();
        if (!n.endsWith(".txt")) continue;
        String hex = n.substring(0, n.length() - 4).toLowerCase(Locale.ROOT);
        if (hex.isEmpty() || matched.contains(hex) || !hex.matches("[a-f0-9]+")) continue;
        String id = PREFIX + hex;
        if (deleted(c, id) || recordedIds.contains(id)) continue;
        String text = read(c, id);
        if (text.trim().isEmpty()) continue;
        long modified = tf.lastModified();
        String day = new SimpleDateFormat("yy.MM.dd HH:mm", Locale.KOREA).format(new Date(modified));
        String name = "녹음 없는 대화 " + day;
        Transcript parsed = new Transcript(text);
        String summary = parsed.summary == null ? "" : parsed.summary;
        String preview = Transcript.preview(text, name);
        if (preview.isEmpty()) preview = "빈 대화";
        out.add(
            new InboxCache.Item(
                id,
                name,
                Transcript.contact(name),
                "",
                0,
                hashText(text),
                Transcript.date(name, modified),
                preview,
                modified,
                summary));
      }
    }
    return out;
  }

  private static String hashText(String text) {
    try {
      return hex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      return "";
    }
  }

  // 삭제와 결과 저장은 같은 잠금으로 직렬화한다. 재사용된 경로에는 새 id를 부여한다.
  static File tombstone(File root, String id) {
    return new File(new File(root, "deleted-recordings"), id.substring(PREFIX.length()).replaceAll("[^a-fA-F0-9]", ""));
  }

  static boolean deleted(Context c, String id) {
    return isLocal(id) && !Files.notExists(tombstone(c.getFilesDir(), id).toPath());
  }

  static String freshId(Context c, File f, String id) {
    for (int depth = 0; depth < 100; depth++) {
      if (!deleted(c, id)) return id;
      String next = versionedId(f, id + ":" + tombstone(c.getFilesDir(), id).lastModified());
      if (next.equals(id)) throw new IllegalStateException();
      id = next;
    }
    throw new IllegalStateException("recording identity");
  }

  static synchronized boolean deleteLocal(Context c, String id, String path) {
    if (!isLocal(id)) return false;
    File marker = tombstone(c.getFilesDir(), id);
    if (!marker.exists() && !saveFile(marker, Long.toString(System.currentTimeMillis()))) return false;
    try {
      if (path != null && !path.isEmpty()) {
        File audio = new File(path);
        if (!audio.isAbsolute() || !Files.notExists(audio.toPath()) && !(audio.isFile() && audio.delete())) {
          marker.delete();
          return false;
        }
      }
      ContextPending.removeCall(new File(c.getFilesDir(), ContextPending.FILE), id);
      File txt = fileFor(c, id), brief = Briefing.fileFor(c, id);
      if (txt != null) Files.deleteIfExists(txt.toPath());
      if (brief != null) Files.deleteIfExists(brief.toPath());
      return true;
    } catch (Exception failure) {
      return false;
    }
  }
}

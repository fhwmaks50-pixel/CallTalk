package kr.hyuni.callbackup;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.*;
import org.json.*;

// 앱으로 직접 녹음한 현장 녹음 파일의 저장 위치·이름 규칙·색인.
// - 저장 위치: /storage/emulated/0/Recordings (삼성 녹음기 폴더). 권한이 없으면 앱 전용 폴더로 대체.
// - 파일 이름: 그 폴더에 이미 있는 파일 이름 패턴을 읽어 맞추고, 못 찾으면 YYYYMMDD_HHMMSS.m4a.
// - 색인: filesDir/recordings.json — 앱이 만든 녹음만 '녹음' 탭에 보여 준다.
final class Recordings {
  static final String INDEX = "recordings.json";
  static final String EXT = ".m4a";
  // recordings.json 색인의 읽기-수정-쓰기를 한 번에 하나씩만 돌린다.
  static final Object INDEX_LOCK = new Object();

  // 폴더에 이미 있는 이름에서 알아보는 패턴들
  static final Pattern DATE_UNDERSCORE = Pattern.compile("^(\\d{8})_(\\d{6})$");
  static final Pattern NUMBERED =
      Pattern.compile("(?i)^(voice|recording|record|rec|녹음|음성\\s?녹음|음성|call)[\\s_-]*(\\d+)$");
  static final Pattern DATE_SEP =
      Pattern.compile("^(\\d{4})(\\D)(\\d{2})\\2(\\d{2})([ _-])(\\d{2})(\\D)(\\d{2})\\7(\\d{2})$");

  private Recordings() {}

  static File targetDir() {
    return new File(Environment.getExternalStorageDirectory(), "Recordings");
  }

  static File fallbackDir(Context c) {
    File base = c.getExternalFilesDir(null);
    if (base == null) base = c.getFilesDir();
    return new File(base, "Recordings");
  }

  // 삼성 녹음기 폴더에 바로 쓸 수 있는지. Android 11+ 에서는 '모든 파일 접근' 권한이 필요하다.
  static boolean targetUsable(Context c) {
    try {
      if (Build.VERSION.SDK_INT >= 30) {
        if (!Environment.isExternalStorageManager()) return false;
      } else if (Build.VERSION.SDK_INT >= 23) {
        if (c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED) return false;
      }
      File d = targetDir();
      if (!d.isDirectory() && !d.mkdirs()) return false;
      return d.isDirectory() && d.canWrite();
    } catch (Exception e) {
      return false;
    }
  }

  static File writableDir(Context c) {
    return targetUsable(c) ? targetDir() : fallbackDir(c);
  }

  static List<String> namesOf(File dir) {
    List<String> out = new ArrayList<>();
    if (dir == null || !dir.isDirectory()) return out;
    String[] list = dir.list();
    if (list != null) for (String n : list) if (n != null && !n.startsWith(".")) out.add(n);
    return out;
  }

  static String stemOf(String name) {
    if (name == null) return "";
    int dot = name.lastIndexOf('.');
    return dot > 0 ? name.substring(0, dot) : name;
  }

  // 다음 녹음 파일 이름(확장자 포함). 폴더에 있는 이름을 읽어 패턴을 맞추고, 못 찾으면
  // YYYYMMDD_HHMMSS.m4a 로 만든다. 같은 이름이 이미 있으면 번호를 붙여 겹치지 않게 한다.
  static String nameFor(List<String> existingNames, long timeMs) {
    List<String> names = existingNames == null ? new ArrayList<>() : existingNames;
    Set<String> taken = new HashSet<>();
    for (String n : names) taken.add(n.toLowerCase(Locale.ROOT));
    Calendar cal = Calendar.getInstance();
    cal.setTimeInMillis(timeMs);

    List<String> dateHits = new ArrayList<>();
    List<String[]> numberHits = new ArrayList<>(); // {prefix, digits}
    List<String[]> sepHits = new ArrayList<>(); // {dateSep, midSep, timeSep}
    for (String name : names) {
      String stem = stemOf(name);
      if (DATE_UNDERSCORE.matcher(stem).matches()) {
        dateHits.add(stem);
        continue;
      }
      Matcher num = NUMBERED.matcher(stem);
      if (num.matches()) {
        numberHits.add(new String[] {stem.substring(0, stem.length() - num.group(2).length()), num.group(2)});
        continue;
      }
      Matcher sep = DATE_SEP.matcher(stem);
      if (sep.matches()) sepHits.add(new String[] {sep.group(2), sep.group(5), sep.group(7)});
    }

    int best = 0;
    String family = "";
    if (!dateHits.isEmpty()) {
      best = dateHits.size();
      family = "date";
    }
    if (!numberHits.isEmpty() && numberHits.size() > best) {
      best = numberHits.size();
      family = "num";
    }
    if (!sepHits.isEmpty() && sepHits.size() > best) {
      best = sepHits.size();
      family = "sep";
    }

    if ("date".equals(family)) {
      String base = stamp(cal, "yyyyMMdd_HHmmss");
      return unique(base, taken);
    }
    if ("num".equals(family)) {
      // 가장 많이 쓰인 접두어를 고르고, 그 접두어의 가장 큰 번호 다음으로 이어 붙인다.
      Map<String, List<String>> byPrefix = new LinkedHashMap<>();
      for (String[] hit : numberHits)
        byPrefix.computeIfAbsent(hit[0], k -> new ArrayList<>()).add(hit[1]);
      String prefix = null;
      for (Map.Entry<String, List<String>> e : byPrefix.entrySet())
        if (prefix == null || e.getValue().size() > byPrefix.get(prefix).size()) prefix = e.getKey();
      List<String> digits = byPrefix.get(prefix);
      int width = 0;
      long max = 0;
      for (String d : digits) {
        width = Math.max(width, d.length());
        try {
          max = Math.max(max, Long.parseLong(d));
        } catch (Exception ignored) {
        }
      }
      width = Math.max(2, width);
      long next = max + 1;
      while (true) {
        String cand = prefix + String.format(Locale.ROOT, "%0" + width + "d", next) + EXT;
        if (!taken.contains(cand.toLowerCase(Locale.ROOT))) return cand;
        next++;
      }
    }
    if ("sep".equals(family)) {
      String s1 = sepHits.get(0)[0], sm = sepHits.get(0)[1], s2 = sepHits.get(0)[2];
      String base =
          String.format(
              Locale.ROOT, "%04d%s%02d%s%02d%s%02d%s%02d%s%02d",
              cal.get(Calendar.YEAR), s1, cal.get(Calendar.MONTH) + 1, s1, cal.get(Calendar.DAY_OF_MONTH),
              sm, cal.get(Calendar.HOUR_OF_DAY), s2, cal.get(Calendar.MINUTE), s2, cal.get(Calendar.SECOND));
      return unique(base, taken);
    }
    return unique(stamp(cal, "yyyyMMdd_HHmmss"), taken);
  }

  private static String stamp(Calendar cal, String pattern) {
    return new SimpleDateFormat(pattern, Locale.ROOT).format(cal.getTime());
  }

  private static String unique(String base, Set<String> taken) {
    String cand = base + EXT;
    int i = 1;
    while (taken.contains(cand.toLowerCase(Locale.ROOT))) {
      cand = base + "_" + i + EXT;
      i++;
    }
    return cand;
  }

  // 지금 시각 기준으로 새 파일을 놓을 곳과 이름.
  static File nextFile(Context c, long timeMs) {
    File dir = writableDir(c);
    if (!dir.isDirectory() && !dir.mkdirs()) dir = fallbackDir(c);
    if (!dir.isDirectory()) dir.mkdirs();
    String name = nameFor(namesOf(dir), timeMs);
    File f = new File(dir, name);
    if (f.exists()) {
      // 아주 드문 경합: 방금 만든 이름이 이미 있으면 번호를 붙인다.
      int i = 1;
      while (f.exists()) f = new File(dir, stemOf(name) + "_" + i++ + EXT);
    }
    return f;
  }

  // ───────────────────────── 색인 ─────────────────────────

  static File indexFile(Context c) {
    return new File(c.getFilesDir(), INDEX);
  }

  static String readText(File f) {
    try {
      return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    } catch (Exception e) {
      return "";
    }
  }

  static List<JSONObject> checkedItems(File file) {
    List<JSONObject> out = new ArrayList<>();
    if (Files.notExists(file.toPath())) return out;
    try {
      String raw = StandardCharsets.UTF_8.newDecoder()
          .decode(java.nio.ByteBuffer.wrap(Files.readAllBytes(file.toPath()))).toString();
      JSONTokener tokens = new JSONTokener(raw);
      JSONArray arr = new JSONObject(tokens).getJSONArray("items");
      if (tokens.nextClean() != 0) throw new IllegalStateException();
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.getJSONObject(i);
        if (!(o.get("path") instanceof String) || !new File(o.getString("path")).isAbsolute()
            || !LocalStore.isLocal(o.getString("id"))) throw new IllegalStateException();
        out.add(o);
      }
      return out;
    } catch (Exception unreadable) {
      throw new IllegalStateException("recording index unavailable", unreadable);
    }
  }

  private static List<JSONObject> rawItems(Context c) {
    try { return checkedItems(indexFile(c)); }
    catch (IllegalStateException unreadable) { return new ArrayList<>(); }
  }

  // 외부 폴더에 결과가 보이기 전에 제외 경로를 먼저 기록한다. 색인 실패 시에도 유지한다.
  private static File reservation(Context c, File file) {
    return new File(new File(c.getFilesDir(), "recording-reservations"),
        LocalStore.idFor(file).substring(LocalStore.PREFIX.length()));
  }

  static boolean reserve(Context c, File file) {
    synchronized (INDEX_LOCK) {
      File pending = reservation(c, file);
      String path = canonicalPath(file.getAbsolutePath());
      if (pending.isFile() && path.equals(readText(pending))) return true;
      return LocalStore.saveFile(pending, path);
    }
  }

  private static Set<String> reserved(Context c) {
    Set<String> out = activePaths();
    File dir = new File(c.getFilesDir(), "recording-reservations");
    if (Files.notExists(dir.toPath())) return out;
    File[] entries = dir.listFiles();
    if (entries == null) throw new IllegalStateException();
    for (File entry : entries) {
      if (entry.getName().endsWith(".tmp")) continue;
      String path = readText(entry);
      if (!new File(path).isAbsolute()) throw new IllegalStateException();
      out.add(path);
    }
    return out;
  }

  private static boolean writeItems(Context c, List<JSONObject> items) {
    try {
      JSONArray arr = new JSONArray();
      for (JSONObject o : items) arr.put(o);
      String json = new JSONObject().put("items", arr).toString();
      return LocalStore.saveFile(indexFile(c), json);
    } catch (Exception e) {
      return false;
    }
  }

  // 녹음이 끝난 파일을 색인에 넣는다. id는 LocalStore와 같은 파일 경로 기반 id라 정리본(.txt)과 이어진다.
  static String add(Context c, File file, long startedAt, long durationMs) {
    return add(c, file, startedAt, durationMs, false);
  }

  // imported=true: 폰 기본 녹음기 등의 파일을 불러온 것(열어도 자동 API 전사를 하지 않는다).
  static String add(Context c, File file, long startedAt, long durationMs, boolean imported) {
    return add(c, file, startedAt, durationMs, imported, false);
  }

  static String add(Context c, File file, long startedAt, long durationMs, boolean imported,
      boolean localOnly) {
    if (c == null || file == null || !file.isFile()) return "";
    synchronized (INDEX_LOCK) {
      if (!file.isFile() || !reserve(c, file)) return "";
      String sig = LocalStore.signature(file);
      if (sig.isEmpty()) return "";
      String id = LocalStore.freshId(c, file, LocalStore.versionedId(file, sig));
      List<JSONObject> items;
      try { items = checkedItems(indexFile(c)); }
      catch (IllegalStateException unreadable) { return ""; }
      for (int i = items.size() - 1; i >= 0; i--)
        if (id.equals(items.get(i).optString("id", "")) ||
            canonicalPath(file.getPath()).equals(canonicalPath(items.get(i).optString("path")))) items.remove(i);
      try {
        JSONObject o =
            new JSONObject()
                .put("id", id)
                .put("path", file.getAbsolutePath())
                .put("sourceSignature", sig)
                .put("name", file.getName())
                .put("startedAt", startedAt)
                .put("durationMs", Math.max(0, durationMs));
        if (localOnly) o.put("localOnly", true);
        if (imported) {
          o.put("imported", true);
          // 불러온 녹음은 확장자를 뗀 파일명을 기본 표시 이름으로 저장한다(예: '우리나라의 가을하늘 2').
          String t = importedTitle(file.getName());
          if (!t.isEmpty()) o.put("title", t);
        }
        items.add(o);
        if (!writeItems(c, items)) return "";
        reservation(c, file).delete();
        return id;
      } catch (Exception failure) {
        return "";
      }
    }
  }

  // ───────── 폰 기본 녹음기 파일 불러오기 ─────────

  static final String[] AUDIO_EXTS = {".m4a", ".mp3", ".wav", ".amr", ".3gp", ".aac", ".ogg"};

  // 순수 확장자 필터(단위 테스트 대상): 알려진 음성 파일 확장자만 true.
  static boolean isAudioFileName(String name) {
    if (name == null) return false;
    String n = name.trim().toLowerCase(Locale.ROOT);
    if (n.isEmpty() || n.startsWith(".")) return false;
    for (String ext : AUDIO_EXTS) {
      if (n.endsWith(ext) && n.length() > ext.length()) return true;
    }
    return false;
  }

  // MediaMetadataRetriever로 재생 길이(ms)를 안전하게 읽는다. 실패하면 0.
  static long durationOf(File file) {
    if (file == null || !file.isFile()) return 0;
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    try {
      r.setDataSource(file.getAbsolutePath());
      String v = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
      if (v == null) return 0;
      long ms = Long.parseLong(v.trim());
      return Math.max(0, ms);
    } catch (Exception e) {
      return 0;
    } finally {
      try {
        r.release();
      } catch (Exception ignored) {
      }
    }
  }

  // 불러온 녹음의 기본 표시 이름(순수 로직): 확장자를 뗀 파일명을 40자로 정리한다.
  static String importedTitle(String fileName) {
    return normalizeTitle(stemOf(fileName == null ? "" : fileName));
  }

  // 하위 폴더 재귀 탐색 최대 깊이(후보 폴더 기준 3단계 아래 폴더까지).
  static final int SCAN_MAX_DEPTH = 3;

  // 재귀 탐색에서 건너뛸 폴더 이름(순수 로직): 통화녹음 폴더와 숨김(.) 폴더.
  // 예) Call, Calls, Call Recording(s), call_recording, 통화, 통화녹음, 통화 녹음 → true.
  //     Voice Recorder, 음성 녹음, Recordings → false.
  static boolean isExcludedDirName(String name) {
    if (name == null) return true;
    String n = name.trim();
    if (n.isEmpty() || n.startsWith(".")) return true;
    String low = n.toLowerCase(Locale.ROOT);
    String compact = low.replaceAll("[\\s_\\-]+", "");
    if (compact.equals("call") || compact.equals("calls")
        || compact.equals("callrecording") || compact.equals("callrecordings")) return true;
    if (low.matches("^call([\\s_\\-].*)$")) return true;
    if (low.contains("통화")) return true;
    return false;
  }

  // dir 아래의 음성 파일(색인에 없고 아직 못 본 것)을 모은다. 하위 폴더는 maxDepth 단계까지 내려가며,
  // 통화녹음·숨김 폴더는 건너뛴다. known=이미 색인된 정규 경로, seen=중복 방지용 정규 경로 집합.
  static void collectAudioFiles(
      File dir, int maxDepth, Set<String> known, Set<String> seen, List<File> out) {
    if (dir == null || out == null || !dir.isDirectory()) return;
    File[] list = dir.listFiles();
    if (list == null) return;
    List<File> subdirs = new ArrayList<>();
    for (File f : list) {
      if (f == null) continue;
      String name = f.getName();
      if (f.isDirectory()) {
        if (maxDepth > 0 && !isExcludedDirName(name)) subdirs.add(f);
        continue;
      }
      if (!f.isFile() || f.length() <= 0) continue;
      if (!isAudioFileName(name)) continue;
      String canon = canonicalPath(f.getAbsolutePath());
      if (known != null && known.contains(canon)) continue;
      if (seen != null && !seen.add(canon)) continue;
      out.add(f);
    }
    if (maxDepth > 0) {
      for (File d : subdirs) collectAudioFiles(d, maxDepth - 1, known, seen, out);
    }
  }

  // 녹음 폴더 후보(앱이 쓰는 Recordings · 삼성 녹음기 Samsung/Recordings · Voice Recorder 계열 · 앱 전용 폴더).
  static List<File> scanDirs(Context c) {
    List<File> dirs = new ArrayList<>();
    Set<String> added = new HashSet<>();
    try {
      File root = Environment.getExternalStorageDirectory();
      if (root != null) {
        addScanDir(dirs, added, new File(root, "Recordings"));
        addScanDir(dirs, added, new File(root, "Samsung/Recordings"));
        addScanDir(dirs, added, new File(root, "Voice Recorder"));
        addScanDir(dirs, added, new File(root, "Samsung/Voice Recorder"));
        addScanDir(dirs, added, new File(root, "Music/Voice Recorder"));
      }
    } catch (Exception ignored) {
    }
    if (c != null) {
      try {
        addScanDir(dirs, added, fallbackDir(c));
      } catch (Exception ignored) {
      }
    }
    return dirs;
  }

  private static void addScanDir(List<File> dirs, Set<String> added, File dir) {
    if (dir == null) return;
    String canon = canonicalPath(dir.getAbsolutePath());
    if (!added.add(canon)) return;
    dirs.add(dir);
  }

  // 아직 색인(recordings.json)에 없는 음성 파일만 최신순으로 돌려준다(하위 폴더 재귀 탐색).
  static List<File> listUnregistered(Context c) {
    List<File> out = new ArrayList<>();
    if (c == null) return out;
    Set<String> known = activePaths();
    // 등록 실패로 보류된 파일도 사용자가 다시 등록할 수 있도록 한다.
    for (JSONObject row : checkedItems(indexFile(c))) known.add(canonicalPath(row.optString("path")));
    Set<String> seen = new HashSet<>();
    for (File dir : scanDirs(c)) {
      collectAudioFiles(dir, SCAN_MAX_DEPTH, known, seen, out);
    }
    out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
    return out;
  }

  // 폴더에 있는 파일을 원본 그대로 색인에 연결한다(복사·이동 없음).
  static String importFile(Context c, File file) {
    if (c == null || file == null || !file.isFile()) return "";
    long at = file.lastModified() > 0 ? file.lastModified() : System.currentTimeMillis();
    if (!reserve(c, file)) return "";
    return add(c, file, at, durationOf(file), true);
  }

  private static String uriDisplayName(Context c, Uri uri) {
    Cursor cur = null;
    try {
      cur = c.getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null);
      if (cur != null && cur.moveToFirst()) {
        String n = cur.getString(0);
        if (n != null && !n.trim().isEmpty()) return n.trim();
      }
    } catch (Exception ignored) {
    } finally {
      if (cur != null) {
        try {
          cur.close();
        } catch (Exception ignored) {
        }
      }
    }
    String last = uri.getLastPathSegment();
    return last == null ? "" : last;
  }

  // SAF(content://)로 고른 파일은 앱 전용 fallbackDir로 안전 복사한 뒤 색인에 등록한다(원본 보존).
  static String importUri(Context c, Uri uri) {
    if (c == null || uri == null) return "";
    String name = uriDisplayName(c, uri);
    String ext = ".m4a";
    int dot = name.lastIndexOf('.');
    if (dot > 0 && dot < name.length() - 1) {
      String e = name.substring(dot).toLowerCase(Locale.ROOT);
      if (e.matches("\\.[a-z0-9]{2,5}")) ext = e;
    }
    String stem = stemOf(name).replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]+", "_").trim();
    if (stem.isEmpty()) stem = "imported_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
    File dir = fallbackDir(c);
    if (!dir.isDirectory() && !dir.mkdirs()) return "";
    File out = new File(dir, stem + ext);
    int i = 1;
    while (out.exists()) out = new File(dir, stem + "_" + i++ + ext);
    InputStream in = null;
    FileOutputStream fos = null;
    try {
      in = c.getContentResolver().openInputStream(uri);
      if (in == null) return "";
      fos = new FileOutputStream(out);
      byte[] buf = new byte[64 * 1024];
      int n;
      while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
      fos.flush();
    } catch (Exception e) {
      try {
        if (out.isFile()) out.delete();
      } catch (Exception ignored) {
      }
      return "";
    } finally {
      try {
        if (in != null) in.close();
      } catch (Exception ignored) {
      }
      try {
        if (fos != null) fos.close();
      } catch (Exception ignored) {
      }
    }
    if (!out.isFile() || out.length() <= 0) {
      try {
        out.delete();
      } catch (Exception ignored) {
      }
      return "";
    }
    long at = out.lastModified() > 0 ? out.lastModified() : System.currentTimeMillis();
    return add(c, out, at, durationOf(out), true);
  }

  static Set<String> recordedIds(Context c) {
    Set<String> out = new HashSet<>();
    if (c == null) return out;
    for (JSONObject o : rawItems(c)) {
      String id = o.optString("id", "");
      if (!id.isEmpty()) out.add(id);
    }
    return out;
  }

  static Set<String> recordedPaths(Context c) {
    synchronized (INDEX_LOCK) {
      Set<String> out = reserved(c);
      for (JSONObject o : checkedItems(indexFile(c))) out.add(canonicalPath(o.optString("path")));
      return out;
    }
  }

  static Set<String> recordedNames(Context c) {
    Set<String> out = new HashSet<>();
    for (String path : recordedPaths(c)) out.add(new File(path).getName().toLowerCase(Locale.ROOT));
    return out;
  }

  // 통화 탭 항목 이름(xxx.m4a.txt)이 현장 녹음 색인의 파일 이름과 같은지(순수 판정 — 단위 테스트 대상).
  static boolean isRecordedEntry(String entryName, Set<String> recordedNames) {
    if (entryName == null || recordedNames == null || recordedNames.isEmpty()) return false;
    String n = entryName.trim();
    if (n.toLowerCase(Locale.ROOT).endsWith(".txt")) n = n.substring(0, n.length() - 4);
    return recordedNames.contains(n.toLowerCase(Locale.ROOT));
  }

  // 색인에 등록된 현장 녹음 경로(정규/절대 경로)와 같은 파일은 통화녹음 스캔 결과에서 뺀다(순수 로직).
  static List<File> withoutRecorded(List<File> files, Set<String> recordedPaths) {
    List<File> out = new ArrayList<>();
    if (files == null) return out;
    if (recordedPaths == null || recordedPaths.isEmpty()) {
      for (File f : files) if (f != null) out.add(f);
      return out;
    }
    for (File f : files) {
      if (f == null) continue;
      String canon;
      try {
        canon = f.getCanonicalPath();
      } catch (Exception e) {
        canon = f.getAbsolutePath();
      }
      if (recordedPaths.contains(canon) || recordedPaths.contains(f.getAbsolutePath())) continue;
      out.add(f);
    }
    return out;
  }

  // ───────────────────────── 표시 이름 지정 · 삭제 ─────────────────────────

  static final int TITLE_MAX = 40;

  // 녹음 표시 이름을 정리한다: 앞뒤 공백·줄바꿈을 한 칸으로 합치고 40자로 자른다.
  // 빈 문자열이면 기본 이름(titleFor)으로 되돌린다.
  static String normalizeTitle(String title) {
    if (title == null) return "";
    String t = title.replaceAll("\\s+", " ").trim();
    if (t.length() > TITLE_MAX) t = t.substring(0, TITLE_MAX).trim();
    return t;
  }

  // recordings.json 색인에서 해당 id의 title만 바꾼다. 실제 .m4a 파일 경로·id·전사본·브리핑은
  // 그대로 두어 이름 규칙과 전사 파이프라인이 깨지지 않는다. 빈 이름이면 title을 지워 기본 이름으로.
  static boolean setTitle(Context c, String id, String title) {
    if (c == null || id == null || id.isEmpty()) return false;
    String t = normalizeTitle(title);
    synchronized (INDEX_LOCK) {
      List<JSONObject> items = rawItems(c);
      boolean found = false;
      for (JSONObject o : items) {
        if (!id.equals(o.optString("id", ""))) continue;
        try {
          if (t.isEmpty()) o.remove("title");
          else o.put("title", t);
          found = true;
        } catch (Exception ignored) {
        }
      }
      if (!found) return false;
      return writeItems(c, items);
    }
  }

  // 삭제 계획(순수 로직): 색인 JSON에서 ids에 해당하는 항목을 골라 지울 파일 경로와
  // 남는 항목을 나눈다. protectedPaths(지금 녹음 중인 파일)에 든 항목은 건드리지 않는다.
  static final class Removal {
    final List<JSONObject> kept = new ArrayList<>();
    final List<String> paths = new ArrayList<>();
    final Set<String> removedIds = new LinkedHashSet<>();
  }

  static Removal planRemoval(String indexJson, Set<String> ids, Set<String> protectedPaths) {
    Removal out = new Removal();
    if (ids == null || ids.isEmpty()) return out;
    if (indexJson == null || indexJson.trim().isEmpty()) return out;
    try {
      JSONArray arr = new JSONObject(indexJson).optJSONArray("items");
      if (arr == null) return out;
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.optJSONObject(i);
        if (o == null) continue;
        String id = o.optString("id", "");
        String path = o.optString("path", "");
        if (!ids.contains(id) || isProtected(path, protectedPaths)) {
          out.kept.add(o);
          continue;
        }
        out.paths.add(path);
        if (!id.isEmpty()) out.removedIds.add(id);
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static String canonicalPath(String path) {
    if (path == null || path.isEmpty()) return "";
    try {
      return new File(path).getCanonicalPath();
    } catch (Exception e) {
      return path;
    }
  }

  private static boolean isProtected(String path, Set<String> protectedPaths) {
    if (protectedPaths == null || protectedPaths.isEmpty()) return false;
    String canon = canonicalPath(path);
    if (protectedPaths.contains(canon)) return true;
    return protectedPaths.contains(path);
  }

  // 지금 녹음 중이거나 마무리 중인 원본 파일 경로(정규화). 없으면 빈 집합.
  static Set<String> activePaths() {
    Set<String> out = new HashSet<>();
    try {
      if (Recorder.isRecording() || Recorder.isStarting() || Recorder.isFinalizing()) {
        String cur = Recorder.currentFilePath();
        if (cur != null && !cur.isEmpty()) {
          out.add(canonicalPath(cur));
          out.add(cur);
        }
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  // 색인에서 ids를 빼고 원본 .m4a · 전사본(.txt) · 브리핑 캐시(.json)를 함께 지운다.
  // 지금 녹음 중인 파일은 안전 가드로 남겨 둔다. 지운 항목 수를 돌려준다.
  static int deleteIds(Context c, Set<String> ids) {
    if (c == null || ids == null || ids.isEmpty()) return 0;
    synchronized (INDEX_LOCK) {
      List<JSONObject> items;
      try { items = checkedItems(indexFile(c)); }
      catch (IllegalStateException unreadable) { return 0; }
      Set<String> active = activePaths();
      int removed = 0;
      for (Iterator<JSONObject> it = items.iterator(); it.hasNext();) {
        JSONObject o = it.next();
        String id = o.optString("id"), path = o.optString("path");
        if (!ids.contains(id) || isProtected(path, active)) continue;
        File audio = new File(path);
        if (audio.exists() && !sameRecording(o, audio)) continue;
        if (!LocalStore.deleteLocal(c, id, path)) continue;
        it.remove();
        removed++;
      }
      return removed > 0 && writeItems(c, items) ? removed : 0;
    }
  }

  static int deleteAll(Context c, List<Item> items) {
    Set<String> ids = new LinkedHashSet<>();
    if (items != null)
      for (Item it : items) if (it != null && it.id != null && !it.id.isEmpty()) ids.add(it.id);
    return deleteIds(c, ids);
  }

  static boolean delete(Context c, Item item) {
    if (item == null || item.id == null || item.id.isEmpty()) return false;
    return deleteIds(c, Collections.singleton(item.id)) > 0;
  }

  // 오래된 방에서 같은 경로를 재사용한 새 파일을 지우지 않는다.
  static boolean deleteById(Context c, String id, String path) {
    return id != null && deleteIds(c, Collections.singleton(id)) > 0;
  }

  static final class Item {
    String id, path, name, title, preview = "", summary = "", when = "";
    long startedAt, durationMs, date;
    int speakerCount;
    boolean hasText;
    boolean imported, localOnly;
  }

  static String titleFor(long at) {
    return new SimpleDateFormat("M/d", Locale.KOREA).format(new Date(at)) + " 현장 녹음";
  }

  // 목록 오른쪽에 붙는 날짜 표시: 오늘이면 '오늘 HH:mm', 어제면 '어제', 아니면 'M/d'.
  static String whenLabel(long at, long now) {
    if (at <= 0) return "";
    Calendar a = Calendar.getInstance();
    a.setTimeInMillis(at);
    Calendar n = Calendar.getInstance();
    n.setTimeInMillis(now);
    String hm = new SimpleDateFormat("HH:mm", Locale.KOREA).format(new Date(at));
    if (a.get(Calendar.YEAR) == n.get(Calendar.YEAR)
        && a.get(Calendar.DAY_OF_YEAR) == n.get(Calendar.DAY_OF_YEAR)) return "오늘 " + hm;
    Calendar y = Calendar.getInstance();
    y.setTimeInMillis(now);
    y.add(Calendar.DAY_OF_YEAR, -1);
    if (a.get(Calendar.YEAR) == y.get(Calendar.YEAR)
        && a.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)) return "어제";
    String pattern = a.get(Calendar.YEAR) == n.get(Calendar.YEAR) ? "M/d" : "yyyy.M.d";
    return new SimpleDateFormat(pattern, Locale.KOREA).format(new Date(at));
  }

  // '녹음' 탭 목록: 색인에 있는 녹음 중 파일이 남아 있는 것만, 최신 순으로.
  static List<Item> list(Context c) {
    List<Item> out = new ArrayList<>();
    if (c == null) return out;
    long now = System.currentTimeMillis();
    List<JSONObject> items = verifiedItems(c);
    for (JSONObject o : items) {
      String path = o.optString("path", "");
      File f = new File(path);
      if (path.isEmpty() || !f.isFile()) {
        continue;
      }
      Item it = new Item();
      it.id = o.optString("id", "");
      if (it.id.isEmpty()) it.id = LocalStore.idFor(f);
      it.path = path;
      it.name = o.optString("name", f.getName());
      it.startedAt = o.optLong("startedAt", f.lastModified());
      it.date = it.startedAt;
      it.durationMs = o.optLong("durationMs", 0);
      it.imported = o.optBoolean("imported", false);
      it.localOnly = o.optBoolean("localOnly", false);
      it.title = o.optString("title", "");
      if (it.title.isEmpty()) it.title = titleFor(it.startedAt);
      it.when = whenLabel(it.startedAt, now);
      String text = LocalStore.read(c, it.id);
      if (!text.trim().isEmpty()) {
        it.hasText = true;
        Transcript t = new Transcript(text);
        it.summary = t.summary == null ? "" : t.summary;
        String preview = Transcript.preview(text, it.name);
        it.preview = preview.isEmpty() ? "빈 대화" : preview;
        it.speakerCount = SpeakerNames.count(t);
      } else {
        it.preview = "전사 전 · 눌러서 정리해요";
      }
      out.add(it);
    }
    out.sort(Comparator.comparingLong((Item it) -> it.startedAt).reversed());
    return out;
  }

  static boolean sameRecording(JSONObject row, File audio) {
    String expected = row.optString("sourceSignature");
    return !expected.isEmpty() && expected.equals(LocalStore.signature(audio));
  }

  private static List<JSONObject> verifiedItems(Context c) {
    synchronized (INDEX_LOCK) {
      List<JSONObject> items = rawItems(c);
      boolean changed = false;
      for (Iterator<JSONObject> itr = items.iterator(); itr.hasNext();) {
        JSONObject row = itr.next();
        File file = new File(row.optString("path"));
        String id = row.optString("id");
        if (LocalStore.deleted(c, id) && java.nio.file.Files.notExists(file.toPath())) {
          if (LocalStore.deleteLocal(c, id, "")) {
            itr.remove();
            changed = true;
          }
          continue;
        }
        String sig = LocalStore.signature(file);
        if (sig.isEmpty()) continue;
        String old = row.optString("sourceSignature");
        if (old.equals(sig)) continue;
        try {
          if (!old.isEmpty()) {
            row.put("id", LocalStore.freshId(c, file, LocalStore.versionedId(file, sig)))
                .put("durationMs", durationOf(file)).put("startedAt", file.lastModified())
                .put("localOnly", true);
            row.remove("title");
          }
          row.put("sourceSignature", sig);
          changed = true;
        } catch (Exception failure) { return Collections.emptyList(); }
      }
      if (changed && !writeItems(c, items)) return Collections.emptyList();
      return items;
    }
  }

  static File publish(Context c, File staging, File requested) throws java.io.IOException {
    synchronized (INDEX_LOCK) {
      for (int n = 0; n < 1000; n++) {
        File dest = n == 0 ? requested : new File(requested.getParentFile(),
            stemOf(requested.getName()) + "_" + n + EXT);
        if (dest.exists()) continue;
        if (c != null && !reserve(c, dest)) throw new java.io.IOException("reserve");
        try {
          java.nio.file.Files.move(staging.toPath(), dest.toPath());
          return dest;
        } catch (java.nio.file.FileAlreadyExistsException collision) {
          if (c != null) reservation(c, dest).delete();
        }
      }
      throw new java.io.IOException("collision");
    }
  }

  static Set<String> driveAudioIds(Context c, String owner) {
    Set<String> out = new HashSet<>();
    Vault v = new Vault(c);
    if (owner == null || owner.isEmpty() || !owner.equals(v.owner())) return out;
    for (String path : recordedPaths(c)) {
      File file = new File(path);
      if (!file.isFile()) continue;
      String k = Vault.key(owner, file, file.length(), file.lastModified());
      android.content.SharedPreferences ledger = v.ledger(k);
      String id = ledger.getString("id" + k, "");
      if (id.isEmpty()) continue;
      try {
        if (Vault.hash(file).equals(ledger.getString("digest" + k, ""))) out.add(id);
      } catch (Exception unreadable) { throw new IllegalStateException(unreadable); }
    }
    return out;
  }

  static boolean recordedAudio(Set<String> ids, String id) {
    return id != null && !id.isEmpty() && ids != null && ids.contains(id);
  }
}

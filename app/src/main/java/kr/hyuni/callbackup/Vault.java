package kr.hyuni.callbackup;

import android.content.*;
import android.net.*;
import android.os.*;
import android.webkit.MimeTypeMap;
import androidx.security.crypto.*;
import com.google.android.gms.auth.api.signin.*;
import java.io.*;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

final class Vault {
  final Context c;
  final SharedPreferences p;
  static final String[] MODELS = {"gpt-4o-mini-transcribe", "whisper-1", "gpt-transcribe"};
  static final String BASE = Environment.getExternalStorageDirectory().getAbsolutePath();
  static final Set<String> DEFAULT =
      new LinkedHashSet<>(Arrays.asList(BASE + "/Recordings/Call", BASE + "/Call"));

  Vault(Context context) {
    c = context.getApplicationContext();
    p = c.getSharedPreferences("vault", 0);
    if (!p.contains("excluded")
        && p.contains("paths")
        && !paths().contains(BASE + "/Recordings/Call"))
      p.edit().putStringSet("excluded", Collections.singleton(BASE + "/Recordings/Call")).apply();
  }

  private SharedPreferences encrypted;

  synchronized SharedPreferences secure() throws Exception {
    if (encrypted != null) return encrypted;
    MasterKey k = new MasterKey.Builder(c).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
    return encrypted =
        EncryptedSharedPreferences.create(
            c,
            "private_keys",
            k,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
  }

  String owner() {
    GoogleSignInAccount a = GoogleSignIn.getLastSignedInAccount(c);
    return a == null || a.getAccount() == null ? "" : a.getAccount().name;
  }

  SharedPreferences ledger(String key) {
    if (p.contains("ok" + key)
        || p.contains("hold" + key)
        || p.contains("attempt" + key)
        || p.contains("partial" + key)) return p;
    return c.getSharedPreferences("receipts_" + key.substring(0, 2), 0);
  }

  boolean enabled() {
    return p.getBoolean("continuous13", false);
  }

  long generation() {
    return p.getLong("runGeneration", 0L);
  }

  boolean online() {
    ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
    NetworkCapabilities n = cm.getNetworkCapabilities(cm.getActiveNetwork());
    return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
  }

  String condition() {
    if (!online()) return "인터넷 연결 대기";
    return c.getSystemService(ConnectivityManager.class).isActiveNetworkMetered()
        ? "데이터 사용량 주의 · 인터넷 연결됨"
        : "인터넷 연결됨";
  }

  BackupPolicy.Settings backupPolicy() {
    return BackupPolicy.of(
        p.getBoolean(BackupPolicy.PREF_WIFI, BackupPolicy.DEFAULT_WIFI),
        p.getBoolean(BackupPolicy.PREF_CHARGE, BackupPolicy.DEFAULT_CHARGE),
        p.getInt(BackupPolicy.PREF_BATTERY, BackupPolicy.DEFAULT_BATTERY));
  }

  boolean onWifi() {
    try {
      ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
      Network n = cm.getActiveNetwork();
      NetworkCapabilities caps = cm.getNetworkCapabilities(n);
      return caps != null
          && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
              || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    } catch (Exception e) {
      return false;
    }
  }

  boolean charging() {
    try {
      BatteryManager bm = c.getSystemService(BatteryManager.class);
      return bm != null && bm.isCharging();
    } catch (Exception e) {
      return false;
    }
  }

  int batteryLevel() {
    try {
      BatteryManager bm = c.getSystemService(BatteryManager.class);
      if (bm == null) return -1;
      int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
      return cap > 0 ? cap : -1;
    } catch (Exception e) {
      return -1;
    }
  }

  // Empty when the user's backup conditions allow a run right now.
  String backupBlockedReason() {
    if (!online()) return "인터넷 연결 대기";
    return backupPolicy().reason(onWifi(), charging(), batteryLevel());
  }

  boolean backupAllowedNow() {
    return backupBlockedReason().isEmpty();
  }

  Set<String> paths() {
    return new TreeSet<>(p.getStringSet("paths", DEFAULT));
  }

  static String ext(File f) {
    String s = f.getName();
    return s.substring(s.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
  }

  static String mime(File f) {
    String s = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(f));
    return s == null ? "application/octet-stream" : s;
  }

  int scanErrors;

  Set<String> roots() {
    Set<String> r = paths();
    if (p.getBoolean("recursive", true)) r.add(BASE + "/Recordings");
    return r;
  }

  boolean allowed(File f) {
    Set<String> roots = roots(), excluded = p.getStringSet("excluded", Collections.emptySet());
    boolean found = false;
    for (File d = f.getParentFile(); d != null; d = d.getParentFile()) {
      if (excluded.contains(d.getPath())) return false;
      if (roots.contains(d.getPath())) found = true;
    }
    if (!found || RecordingTree.blocked(f.getParentFile())) return false;
    try {
      return !Recordings.recordedPaths(c).contains(f.getCanonicalPath());
    } catch (Exception unavailable) {
      return false;
    }
  }

  List<File> files() {
    RecordingTree tree = new RecordingTree();
    tree.extraAudio =
        f -> {
          if (mime(f).startsWith("audio/")) return true;
          if (Build.VERSION.SDK_INT < 31) return false;
          try (android.database.Cursor cur =
              c.getContentResolver()
                  .query(
                      android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                      new String[] {"_id"},
                      "_data=? AND is_recording=1",
                      new String[] {f.getPath()},
                      null)) {
            return cur != null && cur.moveToFirst();
          }
        };
    List<File> out = tree.scan(roots(), p.getStringSet("excluded", Collections.emptySet()));
    // 현장 녹음·불러온 녹음(recordings.json 색인)은 통화녹음 백업·자동 전사에 섮이지 않게 제외한다.
    try {
      out = Recordings.withoutRecorded(out, Recordings.recordedPaths(c));
    } catch (Exception unavailable) {
      scanErrors = tree.errors + 1;
      return new ArrayList<>();
    }
    scanErrors = tree.errors;
    return out;
  }

  boolean voice(File f) throws Exception {
    boolean music = false, recording = false;
    String[] cols =
        Build.VERSION.SDK_INT >= 31
            ? new String[] {"is_music", "is_recording"}
            : new String[] {"is_music"};
    try (android.database.Cursor cursor =
        c.getContentResolver()
            .query(
                android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                cols,
                "_data=?",
                new String[] {f.getPath()},
                null)) {
      if (cursor == null) throw new IOException("media");
      while (cursor.moveToNext()) {
        music |= cursor.getInt(0) != 0;
        recording |= cols.length > 1 && cursor.getInt(1) != 0;
      }
    }
    android.media.MediaMetadataRetriever m = new android.media.MediaMetadataRetriever();
    try {
      m.setDataSource(f.getPath());
      boolean video = "yes".equalsIgnoreCase(m.extractMetadata(17));
      boolean audio = "yes".equalsIgnoreCase(m.extractMetadata(16));
      boolean tags = m.extractMetadata(1) != null && m.extractMetadata(2) != null;
      if (!audio && !video) return tracks(f, music, recording, tags);
      return RecordingTree.accept(audio, video, music, recording, tags);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      return tracks(f, music, recording, false);
    } finally {
      m.release();
    }
  }

  boolean tracks(File f, boolean music, boolean recording, boolean tags) throws Exception {
    android.media.MediaExtractor x = new android.media.MediaExtractor();
    try {
      x.setDataSource(f.getPath());
      boolean audio = false, video = false;
      for (int i = 0; i < x.getTrackCount(); i++) {
        String mime = x.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME);
        if (mime == null) throw new IOException("media");
        audio |= mime.startsWith("audio/");
        video |= mime.startsWith("video/");
      }
      if (!audio && !video) throw new IOException("media");
      return RecordingTree.accept(audio, video, music, recording, tags);
    } finally {
      x.release();
    }
  }

  static String hex(byte[] b) {
    StringBuilder s = new StringBuilder();
    for (byte x : b) s.append(Integer.toHexString((x & 255) + 256).substring(1));
    return s.toString();
  }

  static String hash(File f) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    try (InputStream in = new FileInputStream(f)) {
      byte[] b = new byte[65536];
      int n;
      while ((n = in.read(b)) != -1) md.update(b, 0, n);
    }
    return hex(md.digest());
  }

  static String key(String account, File f, long size, long time) {
    try {
      return hex(
          MessageDigest.getInstance("SHA-256")
              .digest(
                  (account + "\n" + f.getAbsolutePath() + "\n" + size + "\n" + time)
                      .getBytes("UTF-8")));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static String today() {
    return LocalDate.now().toString();
  }

  void count(String type) {
    String k = type + today();
    p.edit().putInt(k, p.getInt(k, 0) + 1).commit();
  }

  void log(String msg) {
    String s =
        LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            + "   "
            + msg
            + "\n"
            + p.getString("logs", "");
    p.edit().putString("logs", s.substring(0, Math.min(1600, s.length()))).apply();
  }

  static String error(Exception e) {
    String s = e.getMessage();
    if (s != null && s.matches("Gemini [0-9]{3}")) return s;
    if ("uncertain".equals(s)) return "대화 정리 응답 확인 불가 · 중복 과금 방지로 보류";
    if ("incomplete".equals(s)) return "대화 정리 형식 또는 길이 확인 필요";
    if ("HTTP 401".equals(s)) return "인증 만료 · 자동 재연결 대기";
    if ("HTTP 403".equals(s)) return "Drive 권한 또는 용량 확인";
    if ("HTTP 429".equals(s)) return "요청 제한 · 자동 재시도";

    if (s != null && s.matches("HTTP [0-9]{3}")) return s;
    if ("folders".equals(s)) return "동일한 백업 폴더가 여러 개예요";
    if (e instanceof SecurityException) return "파일 권한 확인";
    if (e instanceof InterruptedIOException) return "전송 중단 · 다음 검사에서 재개";
    if (s != null)
      return switch (s) {
        case "media" -> "미디어 형식 확인 불가";
        case "hash", "id", "proof" -> "원본 또는 원격 검증 실패";
        case "expired" -> "세션 만료 · 다음 검사에서 재연결";
        case "range", "session" -> "전송 위치 확인 실패";
        case "changed" -> "파일 변경 감지";
        case "delete" -> "삭제 보류 · 권한 또는 재검증 확인";
        default -> e.getClass().getSimpleName();
      };
    return e.getClass().getSimpleName();
  }
}

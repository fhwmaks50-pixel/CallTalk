package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import org.json.*;

// GitHub Releases 기반 무료 인앱 업데이터.
// https://api.github.com/repos/fhwmaks50-pixel/CallTalk/releases/latest 에서
// tag_name(예: v1.0.1)·body(릴리스 노트)·첫 .apk 자산 URL을 읽는다.
final class Updater {
  static final String API_URL =
      "https://api.github.com/repos/fhwmaks50-pixel/CallTalk/releases/latest";
  static final ExecutorService IO = Executors.newSingleThreadExecutor();
  static final int SETTINGS = 905;
  static final String PREF_LAST = "lastCheck",
      PREF_DISMISSED_VERSION = "dismissedVersion",
      PREF_DISMISSED_AT = "dismissedAt";

  static final class Release {
    final String tag, version, notes, apkUrl, pageUrl;

    Release(String tag, String version, String notes, String apkUrl, String pageUrl) {
      this.tag = tag;
      this.version = version;
      this.notes = notes;
      this.apkUrl = apkUrl;
      this.pageUrl = pageUrl;
    }
  }

  static boolean live(Activity a) {
    return !a.isFinishing() && !a.isDestroyed();
  }

  static void tell(Activity a, String s) {
    a.runOnUiThread(
        () -> {
          if (live(a)) Toast.makeText(a, s, Toast.LENGTH_LONG).show();
        });
  }

  // "v1.2.3" / "1.2" → "1.2.3" / "1.2.0" 처럼 숫자 세 자리로 정규화한다. 숫자·점 외에는 거부.
  static String normalizeVersion(String raw) {
    if (raw == null) return "";
    String s = raw.trim();
    if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1).trim();
    if (s.isEmpty()) return "";
    String[] parts = s.split("\\.", -1);
    if (parts.length < 1 || parts.length > 3) return "";
    int[] nums = new int[3];
    for (int i = 0; i < parts.length; i++) {
      if (parts[i].isEmpty() || !parts[i].matches("\\d+")) return "";
      try {
        nums[i] = Integer.parseInt(parts[i]);
      } catch (Exception e) {
        return "";
      }
      if (nums[i] < 0) return "";
    }
    return nums[0] + "." + nums[1] + "." + nums[2];
  }

  static int compare(String a, String b) {
    String[] x = a.split("\\."), y = b.split("\\.");
    for (int i = 0; i < 3; i++) {
      int xv = i < x.length ? Integer.parseInt(x[i]) : 0;
      int yv = i < y.length ? Integer.parseInt(y[i]) : 0;
      if (xv != yv) return Integer.compare(xv, yv);
    }
    return 0;
  }

  // 최신 버전이 현재(빌드) 버전보다 새로울 때만 true. 형식이 깨졌으면 false.
  static boolean newer(String latestVersion, String currentVersion) {
    String l = normalizeVersion(latestVersion), c = normalizeVersion(currentVersion);
    if (l.isEmpty() || c.isEmpty()) return false;
    return compare(l, c) > 0;
  }

  // GitHub Releases API의 릴리스 JSON 한 건을 파싱한다. 초안·프리릴리스·APK 없음은 null.
  static Release parseRelease(JSONObject o) {
    if (o == null || o.optBoolean("draft", false) || o.optBoolean("prerelease", false))
      return null;
    String rawTag = o.optString("tag_name", "").trim();
    String version = normalizeVersion(rawTag);
    if (version.isEmpty()) return null;
    String apk = "";
    JSONArray assets = o.optJSONArray("assets");
    if (assets != null) {
      for (int i = 0; i < assets.length(); i++) {
        JSONObject asset = assets.optJSONObject(i);
        if (asset == null) continue;
        String url = asset.optString("browser_download_url", "").trim();
        String name = asset.optString("name", "").trim();
        if (url.startsWith("https://")
            && (name.toLowerCase(Locale.ROOT).endsWith(".apk")
                || url.toLowerCase(Locale.ROOT).endsWith(".apk"))) {
          apk = url;
          break;
        }
      }
    }
    if (apk.isEmpty()) return null;
    return new Release(
        rawTag,
        version,
        o.optString("body", "").trim(),
        apk,
        o.optString("html_url", "").trim());
  }

  static SharedPreferences prefs(Activity a) {
    return a.getSharedPreferences("vault", 0);
  }

  static boolean notifyEnabled(SharedPreferences p) {
    return p.getBoolean(UpdateGate.PREF_NOTIFY, true);
  }

  // Called when an activity comes back to the foreground; checks at most every 15 minutes.
  static void checkOnResume(Activity a) {
    SharedPreferences p = prefs(a);
    long now = System.currentTimeMillis();
    if (UpdateGate.autoAllowed(notifyEnabled(p), p.getLong(PREF_LAST, 0), now)) check(a, false);
  }

  static void check(Activity a, boolean manual) {
    final SharedPreferences p = prefs(a);
    // 자동 확인은 설정의 "업데이트 알림 받기"가 켜져 있을 때만 돈다.
    // 수동 확인(설정 → 업데이트 확인)은 꺼져 있어도 언제든 최신 버전과 릴리스 노트를 보여 준다.
    if (!manual && !notifyEnabled(p)) return;
    long now = System.currentTimeMillis();
    if (!manual && !UpdateGate.autoDue(p.getLong(PREF_LAST, 0), now)) return;
    if (manual) tell(a, "업데이트 확인 중…");
    p.edit().putLong(PREF_LAST, now).apply();
    IO.execute(
        () -> {
          try (Response r =
              Drive.HTTP
                  .newCall(
                      new Request.Builder()
                          .url(API_URL)
                          .header("Accept", "application/vnd.github+json")
                          .header("X-GitHub-Api-Version", "2022-11-28")
                          .build())
                  .execute()) {
            if (r.code() == 404) {
              if (manual) tell(a, "등록된 업데이트가 없어요");
              return;
            }
            if (!r.isSuccessful() || r.body() == null) throw new IOException();
            Release release = parseRelease(new JSONObject(r.body().string()));
            if (release == null) {
              if (manual) tell(a, "등록된 업데이트가 없어요");
              return;
            }
            boolean isNewer = newer(release.version, BuildConfig.VERSION_NAME);
            boolean prompt =
                UpdateGate.shouldPrompt(
                    manual,
                    isNewer,
                    release.version,
                    p.getString(PREF_DISMISSED_VERSION, ""),
                    p.getLong(PREF_DISMISSED_AT, 0),
                    System.currentTimeMillis());
            if (!prompt) return;
            a.runOnUiThread(
                () -> {
                  if (!live(a)) return;
                  String notes =
                      release.notes.isEmpty()
                          ? (isNewer ? "새 버전을 설치할까요?" : "현재 최신 버전을 쓰고 있어요.")
                          : release.notes;
                  AlertDialog.Builder b =
                      new AlertDialog.Builder(a)
                          .setTitle(
                              isNewer
                                  ? "녹음업톡 " + release.version + " 업데이트"
                                  : "녹음업톡 " + release.version + " · 최신 버전")
                          .setMessage(notes);
                  if (isNewer) {
                    b.setPositiveButton(
                            "다운로드 및 설치", (dialog, n) -> download(a, release.apkUrl, release.version))
                        .setNegativeButton(
                            "나중에",
                            (dialog, n) ->
                                p.edit()
                                    .putString(PREF_DISMISSED_VERSION, release.version)
                                    .putLong(PREF_DISMISSED_AT, System.currentTimeMillis())
                                    .apply());
                  } else {
                    b.setPositiveButton("확인", null);
                  }
                  b.show();
                });
          } catch (Exception e) {
            if (manual) tell(a, "업데이트 확인 실패");
          }
        });
  }

  static File apk(Activity a) {
    return new File(a.getCacheDir(), "updates/CallTalk.apk");
  }

  static void download(Activity a, String url, String version) {
    tell(a, "설치 파일을 다운로드하고 있어요");
    IO.execute(
        () -> {
          File dest = apk(a);
          dest.getParentFile().mkdirs();
          File part = new File(dest.getParent(), "pending.apk");
          try {
            HttpUrl link = HttpUrl.get(url);
            for (int i = 0; i < 6; i++) {
              if (!link.isHttps()) throw new IOException();
              try (Response r =
                  Drive.HTTP.newCall(new Request.Builder().url(link).build()).execute()) {
                if (r.isRedirect()) {
                  link = link.resolve(r.header("Location"));
                  continue;
                }
                if (r.code() != 200) throw new IOException();
                try (InputStream in = r.body().byteStream();
                    FileOutputStream out = new FileOutputStream(part)) {
                  byte[] b = new byte[65536];
                  long total = 0;
                  int n;
                  while ((n = in.read(b)) != -1) {
                    total += n;
                    if (total > 256L * 1024 * 1024) throw new IOException();
                    out.write(b, 0, n);
                  }
                }
                int target = verifyApk(a, part, version);
                if (target <= 0 || !part.renameTo(dest)) throw new IOException();
                a.getSharedPreferences("install", 0).edit().putInt("target", target).commit();
                a.runOnUiThread(
                    () -> {
                      if (live(a)) install(a, true);
                    });
                return;
              }
            }
            throw new IOException();
          } catch (Exception e) {
            tell(a, "다운로드 또는 버전·서명 확인 실패");
          } finally {
            part.delete();
          }
        });
  }

  static Signature[] signers(PackageInfo p) {
    return Build.VERSION.SDK_INT >= 28 ? p.signingInfo.getApkContentsSigners() : p.signatures;
  }

  // APK 파일의 패키지 이름·서명·버전 코드·버전 이름을 확인하고 설치할 versionCode를 돌려준다.
  // 하나라도 맞지 않으면 -1.
  static int verifyApk(Activity a, File f, String expectedVersion) throws Exception {
    int flags =
        Build.VERSION.SDK_INT >= 28
            ? PackageManager.GET_SIGNING_CERTIFICATES
            : PackageManager.GET_SIGNATURES;
    PackageManager pm = a.getPackageManager();
    PackageInfo next = pm.getPackageArchiveInfo(f.getPath(), flags),
        now = pm.getPackageInfo(a.getPackageName(), flags);
    if (next == null || !a.getPackageName().equals(next.packageName)) return -1;
    long code = Build.VERSION.SDK_INT >= 28 ? next.getLongVersionCode() : next.versionCode;
    if (code > Integer.MAX_VALUE || code <= BuildConfig.VERSION_CODE) return -1;
    String version = expectedVersion == null ? "" : expectedVersion.trim();
    if (!version.isEmpty()
        && next.versionName != null
        && !version.equals(next.versionName.trim())) return -1;
    Signature[] signatures = signers(now);
    Signature[] nextSignatures = signers(next);
    if (signatures == null
        || signatures.length == 0
        || nextSignatures == null
        || nextSignatures.length == 0
        || !Arrays.equals(signatures, nextSignatures)) return -1;
    return (int) code;
  }

  static void back(Activity a, int request) {
    if (request == SETTINGS) install(a, false);
  }

  static void install(Activity a, boolean ask) {
    try {
      if (!a.getPackageManager().canRequestPackageInstalls()) {
        if (ask)
          a.startActivityForResult(
              new Intent(
                  Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                  Uri.parse("package:" + a.getPackageName())),
              SETTINGS);
        else tell(a, "이 앱의 설치 권한이 필요해요");
        return;
      }
      File f = apk(a);
      int target = a.getSharedPreferences("install", 0).getInt("target", -1);
      if (verifyApk(a, f, "") != target) throw new IOException();
      Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".updates", f);
      a.startActivity(
          new Intent(Intent.ACTION_VIEW)
              .setDataAndType(uri, "application/vnd.android.package-archive")
              .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    } catch (Exception e) {
      tell(a, "설치 화면을 열 수 없어요");
    }
  }
}

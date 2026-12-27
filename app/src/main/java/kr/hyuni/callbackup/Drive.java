package kr.hyuni.callbackup;

import android.content.Context;
import com.google.android.gms.auth.GoogleAuthUtil;
import com.google.android.gms.auth.api.identity.*;
import com.google.android.gms.auth.api.signin.*;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.json.*;

final class Drive {
  static final Scope SCOPE = new Scope("https://www.googleapis.com/auth/drive");
  static final String BASE = "https://www.googleapis.com/drive/v3/files",
      ROOT = "통화녹음_백업",
      DIR = "application/vnd.google-apps.folder",
      FIELDS =
          "id,name,size,parents,trashed,sha256Checksum,modifiedTime,appProperties,webViewLink,mimeType";
  static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  // 전사문(.txt) 한 건의 최대 읽기 크기(바이트). 이보다 큰 파일은 받지 않아 메모리 부족을 막는다.
  static final long MAX_TEXT = 4_000_000L;
  static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .retryOnConnectionFailure(false)
          .followRedirects(false)
          .readTimeout(180, TimeUnit.SECONDS)
          .writeTimeout(120, TimeUnit.SECONDS)
          .callTimeout(240, TimeUnit.SECONDS)
          .build();
  volatile String token;
  final String owner;
  final Context context;

  static GoogleSignInClient client(Context c) {
    return GoogleSignIn.getClient(
        c,
        new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(SCOPE)
            .build());
  }

  final OkHttpClient http;

  static AuthorizationRequest authorization(Context c) throws IOException {
    GoogleSignInAccount a = GoogleSignIn.getLastSignedInAccount(c);
    if (a == null || a.getAccount() == null) throw new IOException("login");
    return AuthorizationRequest.builder()
        .setAccount(a.getAccount())
        .setRequestedScopes(Collections.singletonList(SCOPE))
        .build();
  }

  static String access(AuthorizationResult grant) throws IOException {
    if (grant.hasResolution()) throw new IOException("consent");
    String t = grant.getAccessToken();
    if (t == null || t.isEmpty()) throw new IOException("authEmpty");
    return t;
  }

  static String explain(Exception e) {
    Throwable cause = e instanceof java.util.concurrent.ExecutionException ? e.getCause() : e;
    if (cause instanceof com.google.android.gms.common.api.ApiException a)
      return "Google 인증 오류 " + a.getStatusCode() + " · 연결 점검 필요";
    return Check.message(e);
  }

  Drive(Context c) throws Exception {
    this(c, null);
  }

  Drive(Context c, AuthorizationResult grant) throws Exception {
    this(c, grant, () -> true);
  }

  Drive(Context c, AuthorizationResult grant, java.util.function.BooleanSupplier running)
      throws Exception {
    http =
        HTTP.newBuilder()
            .dispatcher(new Dispatcher())
            .connectionPool(new ConnectionPool())
            .addInterceptor(new DriveAuth(() -> token, this::renew, running))
            .build();
    context = c.getApplicationContext();
    GoogleSignInAccount a = GoogleSignIn.getLastSignedInAccount(c);
    if (a == null || a.getAccount() == null) throw new IOException("login");
    owner = a.getAccount().name;
    token =
        access(
            grant != null
                ? grant
                : Tasks.await(
                    Identity.getAuthorizationClient(context).authorize(authorization(c)),
                    35,
                    TimeUnit.SECONDS));
    if (!owner.equals(new Vault(context).owner())) throw new IOException("login");
  }

  String diagnose() throws Exception {
    JSONObject r =
        new JSONObject(
            call(
                new Request.Builder()
                    .url(
                        "https://www.googleapis.com/drive/v3/about?fields=storageQuota(limit,usage)")));
    JSONObject q = r.optJSONObject("storageQuota");
    String msg =
        Check.quota(
            q == null ? -1 : q.optLong("limit", -1), q == null ? -1 : q.optLong("usage", -1));
    String root = folder("root", ROOT, false);
    return msg + (root == null ? " · 첫 백업 시 폴더 생성" : " · 백업 폴더 확인");
  }

  String request(Request.Builder b, String key) throws Exception {
    return request(http, b, key);
  }

  private String request(OkHttpClient client, Request.Builder b, String key) throws Exception {
    try (Response r = client.newCall(b.header("Authorization", "Bearer " + key).build()).execute()) {
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      return r.body().string();
    }
  }

  String call(Request.Builder b) throws Exception {
    return request(b, token);
  }

  synchronized void renew(String used) throws IOException {
    if (!token.equals(used)) return;
    try {
      if (!owner.equals(new Vault(context).owner())) throw new IOException("login");
      GoogleAuthUtil.clearToken(context, used);
      String fresh =
          access(
              Tasks.await(
                  Identity.getAuthorizationClient(context).authorize(authorization(context)),
                  35,
                  TimeUnit.SECONDS));
      if (!owner.equals(new Vault(context).owner())) throw new IOException("login");
      token = fresh;
    } catch (IOException e) {
      throw e;
    } catch (Exception e) {
      throw new IOException("HTTP 401", e);
    }
  }

  void replaceText(String id, String original, String next) throws Exception {
    if (!owner.equals(new Vault(context).owner())) throw new IOException("login");
    String tag;
    try (Response r =
        http.newCall(new Request.Builder().url(BASE + "/" + id + "?alt=media").build()).execute()) {
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      tag = r.header("ETag");
      if (!BubbleEdit.needsWrite(original, next, r.body().string())) return;
    }
    Request.Builder b =
        new Request.Builder()
            .url(
                "https://www.googleapis.com/upload/drive/v3/files/"
                    + id
                    + "?uploadType=media&fields=id")
            .patch(RequestBody.create(MediaType.get("text/plain; charset=utf-8"), next));
    requireDestination(meta(id).getJSONArray("parents").getString(0));
    if (!BubbleEdit.strongTag(tag)) throw new IOException("no validator");
    b.header("If-Match", tag);
    if (!id.equals(new JSONObject(call(b)).getString("id")) || !next.equals(read(id)))
      throw new IOException("conflict");
  }

  static String quote(String s) {
    return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
  }

  // 영구 삭제하지 않고 Drive 휴지통으로 옮긴다(실수해도 Drive 휴지통에서 복구 가능).
  // 성공하면 응답에서 id·trashed=true 를 확인했을 때만 true.
  boolean trash(String id) throws Exception {
    if (id == null || id.isEmpty()) return true;
    JSONObject body = new JSONObject().put("trashed", true);
    JSONObject r =
        new JSONObject(
            call(
                new Request.Builder()
                    .url(BASE + "/" + id + "?fields=id,trashed")
                    .patch(RequestBody.create(JSON, body.toString()))));
    return id.equals(r.optString("id")) && r.optBoolean("trashed", false);
  }

  List<JSONObject> list(String parent, String filter) throws Exception {
    List<JSONObject> files = new ArrayList<>();
    String next = "";
    do {
      HttpUrl.Builder u =
          HttpUrl.get(BASE)
              .newBuilder()
              .addQueryParameter(
                  "q",
                  quote(parent)
                      + " in parents and trashed=false"
                      + (filter.isEmpty() ? "" : " and (" + filter + ")"))
              .addQueryParameter("fields", "nextPageToken,incompleteSearch,files(" + FIELDS + ")")
              .addQueryParameter("pageSize", "1000");
      if (!next.isEmpty()) u.addQueryParameter("pageToken", next);
      JSONObject page = new JSONObject(call(new Request.Builder().url(u.build())));
      if (page.optBoolean("incompleteSearch")) throw new IOException();
      JSONArray a = page.getJSONArray("files");
      for (int i = 0; i < a.length(); i++) files.add(a.getJSONObject(i));
      next = page.optString("nextPageToken", "");
    } while (!next.isEmpty());
    return files;
  }

  JSONObject meta(String id) throws Exception {
    return new JSONObject(
        call(
            new Request.Builder()
                .url(
                    HttpUrl.get(BASE + "/" + id)
                        .newBuilder()
                        .addQueryParameter("fields", FIELDS)
                        .build())));
  }

  static JSONObject info(String parent, String name) throws Exception {
    return new JSONObject().put("name", name).put("parents", new JSONArray().put(parent));
  }

  String folder(String parent, String name, boolean create) throws Exception {
    List<JSONObject> dirs = list(parent, "mimeType='" + DIR + "' and name=" + quote(name));
    if (dirs.size() > 1) throw new IOException("folders");
    if (!dirs.isEmpty()) return dirs.get(0).getString("id");
    if (!create) return null;
    if (!"root".equals(parent) && !shareAllowed(parent)) throw new IOException("shared");
    return new JSONObject(
            call(
                new Request.Builder()
                    .url(BASE)
                    .post(
                        RequestBody.create(
                            JSON, info(parent, name).put("mimeType", DIR).toString()))))
        .getString("id");
  }

  String upload(JSONObject info, RequestBody data) throws Exception {
    requireDestination(info.getJSONArray("parents").getString(0));
    MultipartBody body =
        new MultipartBody.Builder()
            .setType(MediaType.get("multipart/related"))
            .addPart(RequestBody.create(JSON, info.toString()))
            .addPart(data)
            .build();
    return new JSONObject(
            call(
                new Request.Builder()
                    .url(
                        "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,size")
                    .post(body)))
        .getString("id");
  }

  private final Deque<String> ids = new ArrayDeque<>();

  String reserve() throws Exception {
    if (ids.isEmpty()) {
      JSONArray a =
          new JSONObject(
                  call(new Request.Builder().url(BASE + "/generateIds?count=100&space=drive")))
              .getJSONArray("ids");
      for (int i = 0; i < a.length(); i++) ids.add(a.getString(i));
    }
    if (ids.isEmpty()) throw new IOException("id");
    return ids.removeFirst();
  }

  String openUpload(JSONObject info, String mime, long length) throws Exception {
    requireDestination(info.getJSONArray("parents").getString(0));
    Request req =
        new Request.Builder()
            .url(
                "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id,size")
            .header("Authorization", "Bearer " + token)
            .header("X-Upload-Content-Type", mime)
            .header("X-Upload-Content-Length", Long.toString(length))
            .post(RequestBody.create(JSON, info.toString()))
            .build();
    try (Response r = http.newCall(req).execute()) {
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      return r.header("Location");
    }
  }

  static Archive.Remote remote(JSONObject r) throws Exception {
    return new Archive.Remote(
        r.getString("id"),
        r.getString("name"),
        r.getJSONArray("parents").getString(0),
        r.getLong("size"),
        r.optString("sha256Checksum", ""),
        !r.getBoolean("trashed"));
  }

  Archive.Remote fetch(String id) throws Exception {
    return remote(meta(id));
  }

  String read(String id) throws Exception {
    return readLimited(id, MAX_TEXT);
  }

  // Streams a text file with a hard byte cap so a huge .txt cannot exhaust memory.
  String readLimited(String id, long max) throws Exception {
    try (Response r =
        http.newCall(new Request.Builder().url(BASE + "/" + id + "?alt=media").build())
            .execute()) {
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      if (r.body() == null) return "";
      try (InputStream in = r.body().byteStream();
          java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
        byte[] buf = new byte[16384];
        int n;
        long total = 0;
        while ((n = in.read(buf)) != -1) {
          total += n;
          if (total > max) throw new IOException("too large");
          out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
      }
    }
  }

  // 텍스트 파일의 앞부분만 Range로 받아 헤더(요약 줄)만 빠르게 확인한다. 전체를 내려받지 않는다.
  String readPrefix(String id, int maxBytes) throws Exception {
    if (maxBytes <= 0) return "";
    Request req =
        new Request.Builder()
            .url(BASE + "/" + id + "?alt=media")
            .header("Range", "bytes=0-" + (maxBytes - 1))
            .build();
    try (Response r = http.newCall(req).execute()) {
      if (!r.isSuccessful() && r.code() != 206) throw new IOException("HTTP " + r.code());
      if (r.body() == null) return "";
      try (InputStream in = r.body().byteStream();
          java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
        byte[] buf = new byte[4096];
        int n, total = 0;
        while (total < maxBytes
            && (n = in.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
          out.write(buf, 0, n);
          total += n;
        }
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
      }
    }
  }

  // 백업 폴더가 나 외의 사람/링크와 공유됐는지 확인한다(상속된 공개 권한 포함).
  boolean sharedWithOthers(String folderId) throws Exception {
    HttpUrl url = HttpUrl.get(BASE + "/" + folderId + "/permissions");
    String next = "";
    boolean own = false;
    do {
      HttpUrl.Builder page = url.newBuilder()
          .addQueryParameter("fields", "nextPageToken,permissions(type,role,emailAddress,domain)")
          .addQueryParameter("supportsAllDrives", "true");
      if (!next.isEmpty()) page.addQueryParameter("pageToken", next);
      JSONObject r = new JSONObject(call(new Request.Builder().url(page.build())));
      JSONArray permissions = r.getJSONArray("permissions");
      if (ShareCheck.sharedWithOthers(permissions, owner)) return true;
      for (int i = 0; i < permissions.length(); i++) {
        JSONObject permission = permissions.getJSONObject(i);
        if (!ShareCheck.isOwn(permission, owner)) return true;
        own |= "owner".equals(permission.getString("role"));
      }
      next = r.optString("nextPageToken", "");
    } while (!next.isEmpty());
    return !own;
  }

  boolean shareAllowed(String folderId) throws Exception {
    Vault v = new Vault(context);
    return owner.equals(v.owner()) && folderId != null && !folderId.isEmpty()
        && (v.p.getBoolean("allowSharedBackup", false) || !sharedWithOthers(folderId));
  }

  // 경로 캐시를 신뢰하지 않고 실제 부모와 현재 계정의 백업 루트를 확인한다.
  void requireDestination(String month) throws Exception {
    if (!shareAllowed(month)) throw new IOException("shared");
    JSONObject actual = meta(month);
    if (actual.getBoolean("trashed") || !DIR.equals(actual.getString("mimeType")))
      throw new IOException("folders");
    String parent = actual.getJSONArray("parents").getString(0);
    if (!shareAllowed(parent) || !parent.equals(folder("root", ROOT, false))
        || !owner.equals(new Vault(context).owner())) throw new IOException("shared");
  }

  // Streams a recording (audio) to a local cache file for single-call re-transcription.
  void download(String id, File dest) throws Exception {
    try (Response r =
        http.newCall(new Request.Builder().url(BASE + "/" + id + "?alt=media").build())
            .execute()) {
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      try (InputStream in = r.body().byteStream();
          FileOutputStream out = new FileOutputStream(dest)) {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
      }
    }
  }

  String transcribe(File f, String key, String model) throws Exception {
    return transcribe(f, key, model, "");
  }

  String transcribe(File f, String key, String model, String prompt) throws Exception {
    MultipartBody.Builder builder =
        new MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("language", "ko");
    String p = SpeechEngines.cleanPrompt(prompt);
    if (!p.isEmpty()) builder.addFormDataPart("prompt", p);
    MultipartBody body =
        builder
            .addFormDataPart(
                "file", "call." + Vault.ext(f), RequestBody.create(MediaType.get(Vault.mime(f)), f))
            .build();
    String s =
        new JSONObject(
                request(AiGuard.client(http, new Vault(context), EngineSettings.OPENAI, key),
                    new Request.Builder()
                        .url("https://api.openai.com/v1/audio/transcriptions")
                        .post(body),
                    key))
            .getString("text")
            .trim();
    if (s.isEmpty()) throw new IOException();
    return s;
  }
}

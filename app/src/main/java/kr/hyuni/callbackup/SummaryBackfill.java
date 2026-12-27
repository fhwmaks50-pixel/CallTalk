package kr.hyuni.callbackup;

import android.content.*;
import androidx.work.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import okhttp3.*;
import org.json.*;

// 빈 요약 자동 채우기(v2.12) 설정·상태·예약(WorkManager)과 글 전용 AI 호출 도우미.
// 실제 파일 탐색·교체는 SummaryBackfillWorker가 하고, 판단 규칙은 SummaryBackfillPolicy에 모아 둔다.
final class SummaryBackfill {
  static final String WORK = "summaryBackfillV212", WORK_NOW = "summaryBackfillV212_now";
  static final ReentrantLock LOCK = new ReentrantLock();
  // 이미 확인한 .txt(파일 ID|체크섬)를 적어 두어, 매 주기마다 유효한 파일을 다시 읽지 않게 한다.
  static final String SEEN_FILE = "summary_backfill_seen.txt";
  static final long SEEN_COMPACT_BYTES = 4_000_000L;

  static final String GROQ_CHAT_URL = "https://api.groq.com/openai/v1/chat/completions";
  static final String GROQ_CHAT_MODEL = "llama-3.3-70b-versatile";

  static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(60, TimeUnit.SECONDS)
          .callTimeout(90, TimeUnit.SECONDS)
          .build();

  private SummaryBackfill() {}

  static String today() {
    return LocalDate.now().toString();
  }

  static boolean enabled(SharedPreferences p) {
    return p != null && p.getBoolean(SummaryBackfillPolicy.PREF_ON, false);
  }

  // Drive 백업이 없거나 로컬 전용 표시(prefLocal)가 남아 있으면 잠근다(v2.9 LocalModeLocks와 동일).
  static boolean localOnly(Vault v) {
    return LocalModeLocks.locked(
        v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  static int todayCount(SharedPreferences p, String today) {
    return SummaryBackfillPolicy.countForDay(
        p.getString(SummaryBackfillPolicy.PREF_DAY, ""),
        p.getInt(SummaryBackfillPolicy.PREF_COUNT, 0),
        today);
  }

  static String status(Vault v) {
    String today = today();
    return SummaryBackfillPolicy.status(
        enabled(v.p),
        localOnly(v),
        todayCount(v.p, today),
        v.p.getString(SummaryBackfillPolicy.PREF_STOP, ""),
        v.p.getString(SummaryBackfillPolicy.PREF_STOP_DAY, ""),
        today);
  }

  static String stop(Vault v) {
    return v.p.getString(SummaryBackfillPolicy.PREF_STOP, "");
  }

  static void setEnabled(Vault v, boolean on) {
    if (v == null || v.p == null) return;
    if (on && localOnly(v)) return;
    SharedPreferences.Editor e = v.p.edit().putBoolean(SummaryBackfillPolicy.PREF_ON, on);
    // 401 인증 오류는 다시 켜면 풀리지만, 429 한도는 그 날이 지나야 풀린다.
    if (on && SummaryBackfillPolicy.STOP_401.equals(stop(v))) clearStop(e);
    e.apply();
    schedule(v);
  }

  // 401 인증 오류 중단은 키를 새로 저장하거나 엔진을 다시 켜거나 이 기능을 다시 켤 때 풀린다.
  static void clearAuthStop(Vault v) {
    if (v == null || v.p == null) return;
    if (!SummaryBackfillPolicy.STOP_401.equals(stop(v))) return;
    SharedPreferences.Editor e = v.p.edit();
    clearStop(e);
    e.apply();
    schedule(v);
  }

  // 429 한도 중단은 당일만 유효하므로 다음 날이면 지운다.
  static void clearStale429(Vault v, String today) {
    if (!SummaryBackfillPolicy.STOP_429.equals(stop(v))) return;
    String stopDay = v.p.getString(SummaryBackfillPolicy.PREF_STOP_DAY, "");
    if (!today.equals(stopDay)) {
      v.p.edit()
          .remove(SummaryBackfillPolicy.PREF_STOP)
          .remove(SummaryBackfillPolicy.PREF_STOP_DAY)
          .remove(SummaryBackfillPolicy.PREF_STOP_AT)
          .apply();
    }
  }

  private static void clearStop(SharedPreferences.Editor e) {
    e.remove(SummaryBackfillPolicy.PREF_STOP)
        .remove(SummaryBackfillPolicy.PREF_STOP_DAY)
        .remove(SummaryBackfillPolicy.PREF_STOP_AT);
  }

  // 실제로 요약을 하나 채워 Drive에 저장했을 때 오늘 횟수를 하나 올린다.
  static synchronized void markDone(Vault v, String fileId, String today) {
    int count = todayCount(v.p, today);
    SharedPreferences.Editor e =
        v.p.edit()
            .putString(SummaryBackfillPolicy.PREF_DAY, today)
            .putInt(SummaryBackfillPolicy.PREF_COUNT, count + 1);
    if (fileId != null && !fileId.isEmpty()) e.remove(SummaryBackfillPolicy.PREF_SKIP + fileId);
    e.apply();
  }

  static void markStop(Vault v, String kind, String today) {
    if (kind == null || kind.isEmpty()) return;
    v.p.edit()
        .putString(SummaryBackfillPolicy.PREF_STOP, kind)
        .putString(SummaryBackfillPolicy.PREF_STOP_DAY, today == null ? "" : today)
        .putLong(SummaryBackfillPolicy.PREF_STOP_AT, System.currentTimeMillis())
        .apply();
  }

  static boolean skipped(SharedPreferences p, String fileId, long now) {
    if (p == null || fileId == null || fileId.isEmpty()) return false;
    return p.getLong(SummaryBackfillPolicy.PREF_SKIP + fileId, 0) > now;
  }

  static void markSkip(Vault v, String fileId, long until) {
    if (fileId == null || fileId.isEmpty()) return;
    v.p.edit().putLong(SummaryBackfillPolicy.PREF_SKIP + fileId, until).apply();
  }

  static void schedule(Vault v) {
    if (v == null || v.c == null) return;
    schedule(v.c, v);
  }

  static void schedule(Context c) {
    if (c == null) return;
    schedule(c, new Vault(c));
  }

  // 백업과 같은 조건(와이파이·충전·배터리 하한)으로 15분마다 조용히 돈다.
  private static void schedule(Context c, Vault v) {
    try {
      WorkManager w = WorkManager.getInstance(c);
      if (!enabled(v.p) || localOnly(v) || v.owner().isEmpty()) {
        w.cancelUniqueWork(WORK);
        w.cancelUniqueWork(WORK_NOW);
        return;
      }
      Constraints cs = Backup.constraints(v);
      w.enqueueUniquePeriodicWork(
          WORK,
          ExistingPeriodicWorkPolicy.UPDATE,
          new PeriodicWorkRequest.Builder(SummaryBackfillWorker.class, 15, TimeUnit.MINUTES)
              .setConstraints(cs)
              .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
              .build());
      w.enqueueUniqueWork(
          WORK_NOW,
          ExistingWorkPolicy.KEEP,
          new OneTimeWorkRequest.Builder(SummaryBackfillWorker.class)
              .setConstraints(cs)
              .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
              .build());
    } catch (Exception ignored) {
    }
  }

  // ── 확인한 파일 장부 ─────────────────────────────────────────────────────

  static synchronized Set<String> loadSeen(Context c) {
    Set<String> out = new HashSet<>();
    if (c == null) return out;
    try {
      File f = new File(c.getFilesDir(), SEEN_FILE);
      if (!f.isFile()) return out;
      try (BufferedReader r =
          new BufferedReader(
              new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
        String line;
        while ((line = r.readLine()) != null) {
          line = line.trim();
          if (!line.isEmpty()) out.add(line);
        }
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static synchronized void appendSeen(Context c, Collection<String> entries) {
    if (c == null || entries == null || entries.isEmpty()) return;
    try {
      File f = new File(c.getFilesDir(), SEEN_FILE);
      if (f.length() > SEEN_COMPACT_BYTES) {
        Set<String> keep = loadSeen(c);
        keep.addAll(entries);
        List<String> all = new ArrayList<>(keep);
        if (all.size() > 20000) all = all.subList(all.size() - 20000, all.size());
        try (Writer w =
            new OutputStreamWriter(new FileOutputStream(f, false), StandardCharsets.UTF_8)) {
          for (String e : all) w.write(e + "\n");
        }
        return;
      }
      try (Writer w =
          new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8)) {
        for (String e : entries) if (e != null && !e.isEmpty()) w.write(e + "\n");
      }
    } catch (Exception ignored) {
    }
  }

  // ── 글 전용 AI 요약 호출 ─────────────────────────────────────────────────

  // 오디오·파일은 보내지 않고 대화 글과 지침만 사용자의 키로 보낸다.
  static String ask(Vault v, String engine, String key, String system, String transcript)
      throws Exception {
    return ask(v, engine, key, system, transcript, false);
  }

  static String ask(Vault v, String engine, String key, String system, String transcript, boolean confirmed)
      throws Exception {
    OkHttpClient guarded = AiGuard.client(HTTP, v, engine, key, confirmed, () -> true);
    if (engine == null || key == null || key.isEmpty()) throw new IOException("empty");
    if (EngineSettings.GEMINI.equals(engine)) {
      JSONObject payload =
          new JSONObject()
              .put(
                  "system_instruction",
                  new JSONObject()
                      .put("parts", new JSONArray().put(new JSONObject().put("text", system))))
              .put(
                  "contents",
                  new JSONArray()
                      .put(
                          new JSONObject()
                              .put(
                                  "parts",
                                  new JSONArray().put(new JSONObject().put("text", transcript)))))
              .put("generationConfig", new JSONObject().put("temperature", 0));
      JSONObject result;
      try {
        result = AiSearch.generate(guarded, key, Continuous.PRIMARY, payload);
      } catch (IOException e) {
        if (!Continuous.fallback(String.valueOf(e.getMessage()))) throw e;
        result = AiSearch.generate(guarded, key, Continuous.SECONDARY, payload);
      }
      return AiSearch.extractGemini(result);
    }
    if (EngineSettings.GROQ.equals(engine)) {
      return chat(guarded, GROQ_CHAT_URL, GROQ_CHAT_MODEL, key, system, transcript);
    }
    if (EngineSettings.OPENAI.equals(engine)) {
      return chat(guarded, AiSearch.OPENAI_CHAT_URL, AiSearch.OPENAI_MODEL, key, system, transcript);
    }
    throw new IOException("engine");
  }

  static String chat(OkHttpClient guarded, String url, String model, String key, String system, String transcript)
      throws Exception {
    JSONObject payload =
        new JSONObject()
            .put("model", model)
            .put("temperature", 0)
            .put(
                "messages",
                new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", system))
                    .put(new JSONObject().put("role", "user").put("content", transcript)));
    Request req =
        new Request.Builder()
            .url(url)
            .header("Authorization", "Bearer " + key)
            .post(RequestBody.create(Gemini.JSON, payload.toString()))
            .build();
    try (Response r = guarded.newCall(req).execute()) {
      String body = r.body() == null ? "" : r.body().string();
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      return new JSONObject(body)
          .getJSONArray("choices")
          .getJSONObject(0)
          .getJSONObject("message")
          .optString("content", "");
    }
  }

  // 요약을 채운 뒤 목록 캐시와 미리보기 파일을 새 내용으로 맞춰, 다음 동기화 전에도
  // 대화 목록에 새 요약이 바로 보이게 한다.
  static void updateLocalCache(
      Context c, String owner, String fileId, String name, String next, JSONObject meta) {
    if (c == null || owner == null || owner.isEmpty() || fileId == null || fileId.isEmpty())
      return;
    try {
      byte[] bytes = next.getBytes(StandardCharsets.UTF_8);
      String version = Vault.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
      File cacheFile = new File(c.getFilesDir(), "inbox_cache.json");
      String oldVersion = CallDelete.versionOf(InboxCache.load(cacheFile, owner), fileId);
      // 빠른 로딩 ON이면 영구 저장소(filesDir/transcripts), OFF면 기존 cacheDir에 저장하고,
      // 알고 있던 이전 버전 미리보기는 새 버전 저장에 성공하면 바로 지운다.
      FastLoad.replacePreview(c, new Vault(c), oldVersion, version, bytes);
      long modified = 0;
      if (meta != null) {
        try {
          modified =
              java.time.Instant.parse(meta.optString("modifiedTime", "")).toEpochMilli();
        } catch (Exception ignored) {
        }
      }
      Transcript parsed = new Transcript(next);
      InboxCache.update(
          cacheFile,
          owner,
          fileId,
          version,
          modified,
          parsed.summary,
          Transcript.preview(next, name));
    } catch (Exception ignored) {
    }
  }
}

package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import androidx.work.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import okhttp3.*;
import org.json.*;

// Gentle periodic AI context correction. It reads transcripts already cached on the phone, asks
// the user's own Gemini/OpenAI key for confident typo fixes a few times a day (well inside free
// tier), writes confident fixes through the same local edit + Drive sync queue as room edits, and
// keeps uncertain ones as '사용자 확인이 필요합니다' suggestions for the room's approve sheet.
final class ContextCorrector {
  static final String PREF_ON = "aiContextCorrect";
  static final String WORK = "ctxCorrect14";
  static final String DAY_COUNT = "ctxDayCount", DAY_KEY = "ctxDay";
  static final String DONE_PREFS = "context_done";
  static final String CHANNEL = "calltalk_confirm";
  static final int NOTICE_ID = 4170;
  static final int DAILY_LIMIT = 12;
  static final ReentrantLock RUN_LOCK = new ReentrantLock();

  static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(60, TimeUnit.SECONDS)
          .callTimeout(90, TimeUnit.SECONDS)
          .build();

  static boolean enabled(SharedPreferences p) {
    return p != null && p.getBoolean(PREF_ON, false);
  }

  static void setEnabled(Vault v, boolean on) {
    v.p.edit().putBoolean(PREF_ON, on).apply();
    schedule(v.c);
    if (on) {
      try {
        WorkManager.getInstance(v.c)
            .enqueueUniqueWork(
                WORK + "_now",
                ExistingWorkPolicy.REPLACE,
                new OneTimeWorkRequest.Builder(ContextCorrectWorker.class)
                    .setConstraints(
                        new Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build())
                    .build());
      } catch (Exception ignored) {
      }
    } else {
      try {
        WorkManager.getInstance(v.c).cancelUniqueWork(WORK + "_now");
      } catch (Exception ignored) {
      }
    }
  }

  static void schedule(Context c) {
    if (c == null) return;
    try {
      Vault v = new Vault(c);
      WorkManager w = WorkManager.getInstance(c);
      boolean localOnly =
          LocalModeLocks.isLocalMode(v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
      if (!enabled(v.p) || localOnly || AiKeys.searchEngine(v).isEmpty()) {
        w.cancelUniqueWork(WORK);
        return;
      }
      Constraints constraints =
          new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
      w.enqueueUniquePeriodicWork(
          WORK,
          ExistingPeriodicWorkPolicy.UPDATE,
          new PeriodicWorkRequest.Builder(ContextCorrectWorker.class, 6, TimeUnit.HOURS)
              .setConstraints(constraints)
              .build());
    } catch (Exception ignored) {
    }
  }

  static File pendingFile(Context c) {
    return new File(c.getFilesDir(), ContextPending.FILE);
  }

  // 하루 사용 횟수를 원자적으로 하나 확보한다. 즉시 작업과 주기 작업이 겹쳐도 한도 안에서만 쓴다.
  static boolean canClaim(boolean enabled, int count) {
    return enabled && count >= 0 && count < DAILY_LIMIT;
  }

  static synchronized boolean claimSlot(Vault v, String today) {
    int count = today.equals(v.p.getString(DAY_KEY, "")) ? v.p.getInt(DAY_COUNT, 0) : 0;
    if (!canClaim(enabled(v.p), count)) return false;
    return v.p.edit().putString(DAY_KEY, today).putInt(DAY_COUNT, count + 1).commit();
  }

  static int run(Context context, int maxPerRun) {
    final Context c = context.getApplicationContext();
    if (!RUN_LOCK.tryLock()) return 0;
    try {
      return runLocked(c, maxPerRun);
    } finally {
      RUN_LOCK.unlock();
    }
  }

  private static int runLocked(Context c, int maxPerRun) {
    Vault v = new Vault(c);
    boolean localOnly =
        LocalModeLocks.isLocalMode(v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
    if (!enabled(v.p) || !v.online() || localOnly) return 0;
    String engine = AiKeys.searchEngine(v);
    if (engine == null || engine.isEmpty()) return 0;
    long generation = AiGuard.generation(engine);
    String owner = v.owner();
    if (owner.isEmpty()) return 0;

    List<InboxCache.Item> items =
        InboxCache.load(new File(c.getFilesDir(), "inbox_cache.json"), owner);
    SharedPreferences done = c.getSharedPreferences(DONE_PREFS, 0);
    PromptConfig cfg = PromptStore.get(c);
    String vocab = v.p.getString(VocabDict.PREF, "");
    int processed = 0;
    for (InboxCache.Item item : items) {
      if (processed >= maxPerRun) break;
      if (item.id.isEmpty() || item.version.isEmpty()) continue;
      if (LocalStore.isLocal(item.id)) continue;
      String mark = PendingQueue.accountTag(owner) + "_v_" + item.id + "_" + item.version;
      if (done.getBoolean(mark, false)) continue;
      File preview = TranscriptStore.find(c.getFilesDir(), c.getCacheDir(), item.version);
      if (preview == null || preview.length() > 180000) continue;
      String raw;
      try {
        raw = new String(Files.readAllBytes(preview.toPath()), StandardCharsets.UTF_8);
      } catch (Exception e) {
        continue;
      }
      Transcript t = new Transcript(raw);
      if (t.lines.isEmpty()) {
        done.edit().putBoolean(mark, true).apply();
        continue;
      }
      long startStamp = EditStamp.get(c, item.id);
      String hint = VocabDict.hint(vocab, Transcript.contact(item.name));
      String system = ContextCorrect.systemPrompt(cfg, hint);
      List<ContextCorrect.Change> changes;
      try {
        if (!owner.equals(v.owner()) || generation != AiGuard.generation(engine)) break;
        changes = ask(v, engine, AiKeys.get(v, engine), system, raw);
        if (!owner.equals(v.owner()) || generation != AiGuard.generation(engine)) break;
      } catch (Exception e) {
        String msg = String.valueOf(e.getMessage());
        if (msg.startsWith("AI ") || msg.matches("Gemini (401|403|429)|HTTP (401|403|429)")) break;
        processed++;
        continue;
      }
      processed++;
      // 응답을 기다리는 동안 사용자가 이 통화를 직접 고쳤으면 자동 적용하지 않는다.
      if (PendingQueue.blocksWrite(c, owner, item.id) || EditStamp.get(c, item.id) != startStamp)
        continue;
      ContextCorrect.Result res = ContextCorrect.apply(raw, changes);
      if (res.changed()) {
        if (PendingQueue.blocksWrite(c, owner, item.id) || EditStamp.get(c, item.id) != startStamp)
          continue;
        if (!commit(c, v, owner, item, raw, res.text)) continue;
      }
      if (!owner.equals(v.owner())) break;
      if (!res.pending.isEmpty()) {
        if (!ContextPending.add(pendingFile(c), item.id, item.title, res.pending, System.currentTimeMillis())) continue;
        notifyPending(c, item, owner);
      }
      if (owner.equals(v.owner()) && generation == AiGuard.generation(engine))
        done.edit().putBoolean(mark, true).apply();
    }
    return processed;
  }

  // Applies the corrected transcript through the same local cache + Drive sync queue as room edits.
  static boolean commit(Context c, Vault v, String owner, InboxCache.Item item, String before, String after) {
    try {
      // 저장 대기열에 먼저 기록한다. 저장에 실패하면 목록 캐시도 바꾸지 않는다.
      if (!owner.equals(v.owner()) || !PendingQueue.mark(c, owner, item.id, before, after)) return false;
      if (!owner.equals(v.owner())) return false;
      byte[] bytes = after.getBytes(StandardCharsets.UTF_8);
      String version = Vault.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
      // 빠른 로딩 ON이면 영구 저장소(filesDir/transcripts), OFF면 기존 cacheDir에 저장하고,
      // 알고 있던 이전 버전(item.version) 미리보기는 새 버전 저장에 성공하면 바로 지운다.
      FastLoad.replacePreview(c, v, item.version, version, bytes);
      Transcript parsed = new Transcript(after);
      InboxCache.update(
          new File(c.getFilesDir(), "inbox_cache.json"),
          owner,
          item.id,
          version,
          System.currentTimeMillis(),
          parsed.summary,
          Transcript.preview(after, item.name));
      if (!owner.equals(v.owner())) return false;
      PendingQueue.flush(c, owner);
      return true;
    } catch (Exception ignored) {
      return false;
    }
  }

  static List<ContextCorrect.Change> ask(Vault v, String engine, String key, String system, String raw)
      throws Exception {
    if (!enabled(v.p) || !AiGuard.current(v, engine, key, false)
        || !claimSlot(v, java.time.LocalDate.now().toString())) throw new IOException("AI disabled");
    OkHttpClient guarded = AiGuard.client(HTTP, v, engine, key, false, () -> enabled(v.p));
    String reply;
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
                                  new JSONArray().put(new JSONObject().put("text", raw)))))
              .put(
                  "generationConfig",
                  new JSONObject().put("temperature", 0).put("responseMimeType", "application/json"));
      JSONObject result;
      try {
        result = AiSearch.generate(guarded, key, Continuous.PRIMARY, payload);
      } catch (IOException e) {
        if (!Continuous.fallback(String.valueOf(e.getMessage()))) throw e;
        result = AiSearch.generate(guarded, key, Continuous.SECONDARY, payload);
      }
      reply = AiSearch.extractGemini(result);
    } else {
      JSONObject payload =
          new JSONObject()
              .put("model", AiSearch.OPENAI_MODEL)
              .put("temperature", 0)
              .put(
                  "messages",
                  new JSONArray()
                      .put(new JSONObject().put("role", "system").put("content", system))
                      .put(new JSONObject().put("role", "user").put("content", raw)));
      Request req =
          new Request.Builder()
              .url(AiSearch.OPENAI_CHAT_URL)
              .header("Authorization", "Bearer " + key)
              .post(RequestBody.create(Gemini.JSON, payload.toString()))
              .build();
      try (Response r = guarded.newCall(req).execute()) {
        String body = r.body() == null ? "" : r.body().string();
        if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
        reply =
            new JSONObject(body)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "");
      }
    }
    return ContextCorrect.checkedReply(reply);
  }

  static void notifyPending(Context c, InboxCache.Item item) {
    notifyPending(c, item, new Vault(c).owner());
  }

  private static void notifyPending(Context c, InboxCache.Item item, String owner) {
    if (!owner.equals(new Vault(c).owner())) return;
    try {
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (nm == null) return;
      NotificationChannel ch =
          new NotificationChannel(CHANNEL, "대화 정리 확인", NotificationManager.IMPORTANCE_DEFAULT);
      ch.setShowBadge(true);
      nm.createNotificationChannel(ch);
      int pending = ContextPending.forCall(pendingFile(c), item.id).size();
      Intent open =
          new Intent(c, RoomActivity.class)
              .putExtra("id", item.id)
              .putExtra("audio", item.audio)
              .putExtra("title", item.title == null || item.title.isEmpty() ? item.name : item.title)
              .putExtra("date", item.date)
              .putExtra("size", item.size)
              .putExtra("owner", owner)
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
      PendingIntent pi =
          PendingIntent.getActivity(
              c,
              item.id.hashCode(),
              open,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification n =
          new Notification.Builder(c, CHANNEL)
              .setSmallIcon(R.drawable.ic_upload)
              .setContentTitle("사용자 확인이 필요합니다")
              .setContentText("대화 정리 제안 " + pending + "건을 확인해 주세요")
              .setContentIntent(pi)
              .setAutoCancel(true)
              .setVisibility(Notification.VISIBILITY_PRIVATE)
              .build();
      nm.notify(NOTICE_ID, n);
    } catch (Exception ignored) {
    }
  }
}

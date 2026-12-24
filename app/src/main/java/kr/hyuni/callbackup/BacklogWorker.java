package kr.hyuni.callbackup;

import android.content.*;
import androidx.work.*;
import java.io.*;
import java.time.*;
import java.util.*;
import okhttp3.*;
import org.json.*;

// 기존 미정리 녹음 천천히 정리 작업자.
// Drive에 이미 백업된 녹음 가운데 대화 정리본(.txt)이 없는 것만 최신순으로 조금씩 정리한다.
// - 백업 조건(Wi-Fi·충전·배터리)을 만족할 때만 15분 주기로 조용히 돈다.
// - 사용자가 켠 엔진 중 키가 있는 것만 저장된 순위대로 쓰고, 꺼진 엔진은 절대 부르지 않는다.
// - 이미 .txt가 있는 녹음은 건드리지 않고(새 id로만 업로드), 429·401이면 즉시 멈춘다.
// - 로컬 전용 모드에서는 어떤 경우에도 외부 전송을 하지 않는다(0건).
public final class BacklogWorker extends Worker {
  static final long DAY = 86400000L;
  static final String TXT_MIME = "text/plain; charset=utf-8";

  final Context c;
  final Vault v;
  volatile Drive drive;

  public BacklogWorker(Context context, WorkerParameters params) {
    super(context, params);
    c = context.getApplicationContext();
    v = new Vault(c);
  }

  @Override
  public void onStopped() {
    Drive d = drive;
    if (d != null) d.http.dispatcher().cancelAll();
    super.onStopped();
  }

  // 작업 도중에도 사용자가 끄거나 로컬 전용으로 바꾸거나 조건이 깨지면 바로 멈춘다.
  boolean stillActive() {
    return !isStopped()
        && Backlog.enabled(v.p)
        && !Backlog.localOnly(v)
        && !v.owner().isEmpty()
        && v.backupBlockedReason().isEmpty();
  }

  @Override
  public Result doWork() {
    if (!Backlog.enabled(v.p)) return Result.success();
    if (Backlog.localOnly(v)) return Result.success();
    if (v.owner().isEmpty()) return Result.success();
    String today = Backlog.today();
    if (!v.backupBlockedReason().isEmpty()) return Result.success();
    Backlog.clearStale429(v, today);
    AiKeys.resync(v);

    String stop = Backlog.stop(v);
    String stopDay = v.p.getString(BacklogPolicy.PREF_STOP_DAY, "");
    int count = Backlog.todayCount(v.p, today);
    int cap = Backlog.cap(v.p);
    if (!BacklogPolicy.canRun(
        Backlog.enabled(v.p), false, true, stop, stopDay, today, count, cap))
      return Result.success();

    List<String> engines =
        BacklogPolicy.readyEngines(
            AiKeys.priority(v.p), AiKeys.enabledSet(v.p), AiKeys.available(v));
    // v1.2.0: 켜져 있고 키가 있는 원격 전사 엔진만 후보. 1순위가 막히면 다음 순위로 자동 전환한다.
    List<String> usable = new ArrayList<>();
    for (String e : engines) {
      if (!AiKeys.ready(v, e)) continue;
      if (!AiGuard.autoTranscribeAllowed(
          false, v.online(), e, AiKeys.on(v.p, e), AiKeys.has(v, e))) continue;
      if (!AiKeys.get(v, e).isEmpty()) usable.add(e);
    }
    if (usable.isEmpty()) return Result.success();

    if (!Backlog.LOCK.tryLock()) return Result.success();
    try {
      if (!stillActive()) return Result.success();
      Drive d = new Drive(c, null, this::stillActive);
      drive = d;
      String rootId = d.folder("root", Drive.ROOT, false);
      if (rootId == null) return Result.success();
      if (!shareAllowed(d, rootId)) return Result.success();

      List<JSONObject> months = new ArrayList<>();
      for (JSONObject m : d.list(rootId, "mimeType='" + Drive.DIR + "'"))
        if (m.optString("name", "").matches("\\d{4}-\\d{2}")) months.add(m);
      months.sort(Comparator.comparing((JSONObject o) -> o.optString("name", "")).reversed());
      // 현장 녹음 색인(recordings.json)의 파일명은 통화 정리 대상에서 제외한다(혼입·과금 방지).
      Set<String> recordedNames = Recordings.recordedNames(c);

      int budget = BacklogPolicy.allowedThisRun(BacklogPolicy.remaining(count, cap), BacklogPolicy.MAX_PER_RUN);
      int done = 0;
      for (JSONObject month : months) {
        if (done >= budget || !stillActive()) break;
        String parent = month.getString("id");
        Set<String> txtStems = new HashSet<>(), txtAudioIds = new HashSet<>();
        List<JSONObject> audios = new ArrayList<>();
        for (JSONObject o : d.list(parent, "")) {
          String n = o.optString("name", "");
          if (Drive.DIR.equals(o.optString("mimeType", ""))) continue;
          if (n.toLowerCase(Locale.ROOT).endsWith(".txt")) {
            txtStems.add(Transcript.stem(n));
            JSONObject props = o.optJSONObject("appProperties");
            if (props != null && !props.optString("audioId", "").isEmpty())
              txtAudioIds.add(props.optString("audioId"));
          } else if (LocalStore.isAudioName(n)) {
            audios.add(o);
          }
        }
        long now = System.currentTimeMillis();
        List<BacklogPolicy.Audio> fresh = new ArrayList<>();
        for (JSONObject o : audios) {
          String id = o.optString("id", ""), name = o.optString("name", "");
          if (id.isEmpty() || name.isEmpty() || o.optLong("size", 0) <= 0) continue;
          if (Recordings.isRecordedEntry(name, recordedNames)) continue;
          if (Backlog.skipped(v.p, id, now)) continue;
          if (BacklogPolicy.hasTranscript(name, id, txtStems, txtAudioIds)) continue;
          long when = recorded(o);
          // 방금 들어온 새 녹음은 실시간 자동 정리와 겹치지 않게 잠시 남겨 둔다.
          if (!BacklogPolicy.oldEnough(when, now)) continue;
          fresh.add(new BacklogPolicy.Audio(id, name, parent, when, o.optLong("size", 0)));
        }
        for (BacklogPolicy.Audio a : BacklogPolicy.newestFirst(fresh)) {
          if (done >= budget || !stillActive()) break;
          if (BacklogPolicy.remaining(Backlog.todayCount(v.p, today), cap) <= 0) break;
          String outcome = processOne(d, a, usable, today);
          if ("stop".equals(outcome)) return Result.success();
          if ("done".equals(outcome)) {
            done++;
            if (done < budget && !cooldown()) break;
          }
        }
      }
      return Result.success();
    } catch (Exception e) {
      // 연결·목록 오류는 다음 주기에 다시 시도한다(즉시 멈춤 사유는 항목 처리 안에서 기록).
      if (Continuous.transientError(e)) return Result.retry();
      return Result.success();
    } finally {
      drive = null;
      Backlog.LOCK.unlock();
    }
  }

  // 백업 작업자와 같은 공유 폴더 안전장치(v2.9 ShareCheck, 24시간 캐시).
  boolean shareAllowed(Drive d, String rootId) throws Exception {
    if (v.p.getBoolean("allowSharedBackup", false)) return true;
    long now = System.currentTimeMillis(), audited = v.p.getLong("shareAuditAt", 0);
    boolean freshAudit = now - audited < DAY && audited <= now;
    boolean shared = freshAudit ? v.p.getBoolean("shareShared", false) : d.sharedWithOthers(rootId);
    if (!freshAudit)
      v.p.edit().putLong("shareAuditAt", now).putBoolean("shareShared", shared).apply();
    return !shared;
  }

  static long recorded(JSONObject o) {
    JSONObject props = o.optJSONObject("appProperties");
    if (props != null) {
      String raw = props.optString("recorded", "");
      if (!raw.isEmpty()) {
        try {
          long r = Long.parseLong(raw.trim());
          if (r > 0) return r;
        } catch (Exception ignored) {
        }
      }
    }
    try {
      return Instant.parse(o.optString("modifiedTime", "")).toEpochMilli();
    } catch (Exception e) {
      return 0;
    }
  }

  // 같은 이름(.txt) 또는 같은 audioId의 정리본이 이 폴더에 이미 있는지. 하나라도 있으면 만들지 않는다.
  boolean transcriptExists(Drive d, String parent, String audioName, String audioId)
      throws Exception {
    String stem = Transcript.stem(audioName);
    String txtName = audioName + ".txt";
    for (JSONObject r : d.list(parent, "name=" + Drive.quote(txtName))) {
      String n = r.optString("name", "");
      if (n.toLowerCase(Locale.ROOT).endsWith(".txt") && Transcript.stem(n).equals(stem))
        return true;
    }
    return false;
  }

  // 항목 하나 처리. "done"(새 정리본 저장) / "skip"(건너뜀) / "stop"(429·401 즉시 중단).
  // v1.2.0: 전사 엔진을 우선순위대로 시도해 용량 초과(HTTP 413)·전사 실패(incomplete 등)면
  // 다음 순위 엔진으로 자동 전환한다. 모든 엔진이 실패했을 때만 오류/중단을 기록한다.
  String processOne(
      Drive d, BacklogPolicy.Audio a, List<String> engines, String today) {
    File clip = null, wav = null;
    PendingTranscribe.mark(v, a.id, a.name);
    try {
      if (transcriptExists(d, a.parent, a.name, a.id)) return "skip";
      String ext = Vault.ext(new File(a.name));
      if (ext.isEmpty()) ext = "m4a";
      clip = File.createTempFile("backlog_", "." + ext, c.getCacheDir());
      d.download(a.id, clip);
      if (!stillActive()) return "stop";
      if (clip.length() <= 0) throw new IOException("empty");
      // 안전 가드: 실제 재생 길이가 3초 미만이면 AI 호출 없이 건너뛴다(같은 항목을 매일 다시 보지 않게 표시).
      long durationMs = Recordings.durationOf(clip);
      if (FullRetranscribe.tooShortForAutoTranscribe(durationMs)) {
        Backlog.markSkip(v, a.id, Long.MAX_VALUE);
        v.log("기존 미정리 정리 건너뜀 · " + a.name + " · 3초 미만");
        return "skip";
      }

      File audio = clip;
      boolean hasGemini = engines.contains(EngineSettings.GEMINI);
      if (SpeechEngines.ext(clip).matches("amr|3ga|awb|3gp")
          || (hasGemini && !ext.matches("m4a|mp3|mpeg|aac|flac|ogg|webm|wav|aiff|opus"))) {
        wav = new File(c.getCacheDir(), "backlog_" + a.id.hashCode() + ".wav");
        SpeechAudio.decode(clip, wav);
        audio = wav;
      }
      // 디코딩한 오디오에서 길이를 다시 재고, 3초 미만이면 AI 호출 전에 건너뛴다.
      if (durationMs <= 0) durationMs = Recordings.durationOf(audio);
      if (FullRetranscribe.tooShortForAutoTranscribe(durationMs)) {
        Backlog.markSkip(v, a.id, Long.MAX_VALUE);
        v.log("기존 미정리 정리 건너뜀 · " + a.name + " · 3초 미만");
        return "skip";
      }
      String hint =
          VocabDict.hint(v.p.getString(VocabDict.PREF, ""), Transcript.contact(a.name));
      String text = transcribeWithFallback(d, a, audio, engines, hint);
      if (text == null) return "stop";
      if (!stillActive()) return "stop";
      // 타임스탬프 환각 필터: 실제 길이(+여유)보다 뒤 시각의 가짜 줄만 남으면 저장하지 않고 건너뛴다.
      text = FullRetranscribe.filterTranscript(text, durationMs);
      if (FullRetranscribe.emptyAfterFilter(text)) {
        Backlog.markSkip(v, a.id, Long.MAX_VALUE);
        v.log("기존 미정리 정리 건너뜀 · " + a.name + " · 환각 의심");
        return "skip";
      }
      if (!Continuous.formatted(text)) throw new IOException("incomplete");

      // 전사하는 동안 다른 경로로 정리본이 생겼다면 덮어쓰지 않고 건너뛴다.
      if (transcriptExists(d, a.parent, a.name, a.id)) return "skip";

      byte[] bytes = text.getBytes("UTF-8");
      // 항상 새 id를 예약해 업로드한다. 기존 파일 id로는 절대 쓰지 않는다.
      String txtId = d.reserve();
      JSONObject props =
          new JSONObject().put("recorded", Long.toString(a.recorded)).put("audioId", a.id);
      String result =
          d.upload(
              Drive.info(a.parent, a.name + ".txt").put("id", txtId).put("appProperties", props),
              RequestBody.create(MediaType.get(TXT_MIME), bytes));
      if (!txtId.equals(result) || !text.equals(d.read(result))) throw new IOException("proof");
      Backlog.markDone(v, a.id, today);
      v.log("기존 미정리 대화 정리 · " + a.name);
      return "done";
    } catch (Exception e) {
      Backlog.markSkip(v, a.id, System.currentTimeMillis() + DAY);
      v.log("기존 미정리 정리 건너뜀 · " + a.name + " · " + SpeechEngines.explain(e));
      return "skip";
    } finally {
      PendingTranscribe.clear(v, a.id);
      if (clip != null) clip.delete();
      if (wav != null) wav.delete();
    }
  }

  // 준비된 엔진을 우선순위대로 시도한다. 성공하면 정규화한 전사문을 돌려주고,
  // 모든 엔진이 429·401로 막히면 중단을 기록하고 null, 그 밖에는 마지막 오류를 던진다.
  String transcribeWithFallback(
      Drive d, BacklogPolicy.Audio a, File audio, List<String> engines, String hint)
      throws Exception {
    Exception last = null;
    String stopKind = BacklogPolicy.STOP_NONE;
    String lastEngine = "";
    for (int i = 0; i < engines.size(); i++) {
      String engine = engines.get(i);
      if (engine == null || engine.isEmpty()) continue;
      if (!stillActive()) return null;
      if (!AiKeys.ready(v, engine)) continue;
      String secret = AiKeys.get(v, engine);
      if (secret.isEmpty()) continue;
      // 전송 직전 다시 확인: 사용자가 끄거나 엔진을 껐으면 부르지 않는다(AiGuard).
      if (!AiGuard.autoTranscribeAllowed(
          Backlog.localOnly(v),
          v.online(),
          engine,
          AiKeys.on(v.p, engine),
          AiKeys.has(v, engine))) continue;
      if (!lastEngine.isEmpty()) {
        v.log(
            EngineSettings.name(lastEngine)
                + " 실패 → "
                + EngineSettings.name(engine)
                + " 자동 전환 · "
                + a.name);
      }
      try {
        String text;
        if (EngineSettings.GEMINI.equals(engine)) {
          Gemini gem = new Gemini(d.http, secret, PromptStore.get(c), hint);
          try {
            text = gem.transcribe(audio);
          } finally {
            rememberGeminiDeletes(gem.failedDeletes);
          }
        } else if (EngineSettings.GROQ.equals(engine)) {
          text = SpeechEngines.transcribeGroq(d.http, secret, audio);
        } else if (EngineSettings.DEEPGRAM.equals(engine)) {
          text = SpeechEngines.transcribeDeepgram(d.http, secret, audio);
        } else {
          text =
              SpeechEngines.transcribeOpenai(
                  d.http, secret, Vault.MODELS[v.p.getInt("model", 0)], audio, hint);
        }
        // v1.2.0: 낯선 화자 라벨(상담원·어머니·Speaker 1 등)은 여기서 정규화한다.
        String normalized = Continuous.normalizeSpeakers(text);
        if (!Continuous.formatted(normalized)) {
          last = new IOException("incomplete");
          lastEngine = engine;
          stopKind = BacklogPolicy.STOP_NONE;
          continue;
        }
        return normalized;
      } catch (Exception e) {
        last = e;
        lastEngine = engine;
        // 마지막으로 실패한 엔진 기준으로 중단 종류를 정한다(앞 엔진의 429가 뒤 엔진의 실패를 가리지 않게).
        stopKind = BacklogPolicy.stopOnError(String.valueOf(e.getMessage()));
        if (!EngineSettings.shouldFallback(String.valueOf(e.getMessage()))) break;
      }
    }
    if (last == null) return null;
    if (!stopKind.isEmpty()) {
      Backlog.markStop(v, stopKind, Backlog.today());
      v.log(
          "기존 미정리 정리 중단 · "
              + (BacklogPolicy.STOP_429.equals(stopKind) ? "429 한도" : "인증 오류 · 키 확인"));
      return null;
    }
    throw last;
  }

  void rememberGeminiDeletes(List<String> names) {
    if (names == null || names.isEmpty()) return;
    synchronized (Backup.GEMINI_DELETE_LOCK) {
      Set<String> queue = new HashSet<>(v.p.getStringSet("geminiDeleteQueue", new HashSet<>()));
      queue.addAll(names);
      v.p.edit().putStringSet("geminiDeleteQueue", queue).apply();
    }
  }

  // 항목 사이 냉각(20초). 그동안에도 끄기·조건 이탈·중단 신호를 살핀다.
  boolean cooldown() {
    long end = System.currentTimeMillis() + BacklogPolicy.COOLDOWN_MS;
    while (true) {
      if (!stillActive()) return false;
      long left = end - System.currentTimeMillis();
      if (left <= 0) return true;
      try {
        Thread.sleep(Math.min(500L, left));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
  }
}

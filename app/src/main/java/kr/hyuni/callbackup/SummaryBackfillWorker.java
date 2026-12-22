package kr.hyuni.callbackup;

import android.content.*;
import androidx.work.*;
import java.io.*;
import java.time.Instant;
import java.util.*;
import okhttp3.*;
import org.json.*;

// 빈 요약 자동 채우기 작업자(v2.12).
// Drive 통화녹음_백업/<YYYY-MM>의 .txt 가운데 헤더 요약이 비어 있는 파일만 골라
// 대화 글만 AI 엔진에 보내 한 줄 요약을 받고, 헤더의 '요약:' 줄만 바꿔 같은 Drive 파일에 저장한다.
// - 백업 조건(Wi-Fi·충전·배터리)과 로컬 전용 모드 차단(AiGuard)을 그대로 따른다.
// - 이미 유효한 요약이 있는 파일, 로컬 편집 대기(PendingQueue/EditStamp)가 있는 파일은 절대 건드리지 않는다.
// - 429·401/403을 만나면 그 자리에서 멈춘다.
public final class SummaryBackfillWorker extends Worker {
  static final long DAY = 86400000L;
  // 전체를 내려받지 않고 헤더만 엿볼 때 읽는 앞부분 바이트.
  static final int PREFIX_BYTES = 4096;
  // 한 번 도는 동안 헤더를 확인해 볼 미확인 파일 상한(유효한 파일이 많아도 오래 붙잡지 않게).
  static final int SCAN_CHECK_LIMIT = 40;

  final Context c;
  final Vault v;
  volatile Drive drive;
  // processOne이 요약을 채운 뒤의 새 파일 서명(다음 주기에 다시 확인하지 않게 장부에 남긴다).
  String lastNewSignature;

  public SummaryBackfillWorker(Context context, WorkerParameters params) {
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
        && SummaryBackfill.enabled(v.p)
        && !SummaryBackfill.localOnly(v)
        && !v.owner().isEmpty()
        && v.backupBlockedReason().isEmpty();
  }

  static final class TxtFile {
    final String id, name, signature;
    final long modified;

    TxtFile(String id, String name, String signature, long modified) {
      this.id = id == null ? "" : id;
      this.name = name == null ? "" : name;
      this.signature = signature == null ? "" : signature;
      this.modified = modified;
    }
  }

  static long modified(JSONObject o) {
    try {
      return Instant.parse(o.optString("modifiedTime", "")).toEpochMilli();
    } catch (Exception e) {
      return 0;
    }
  }

  // 파일 ID와 내용 체크섬(없으면 크기·수정시각)으로 "이 내용은 이미 확인했다"를 구분한다.
  static String signature(JSONObject o) {
    String id = o.optString("id", "");
    String sum = o.optString("sha256Checksum", "");
    if (sum.isEmpty()) sum = o.optLong("size", 0) + ":" + o.optString("modifiedTime", "");
    return id + "|" + sum;
  }

  @Override
  public Result doWork() {
    if (!SummaryBackfill.enabled(v.p)) return Result.success();
    if (SummaryBackfill.localOnly(v)) return Result.success();
    if (v.owner().isEmpty()) return Result.success();
    String today = SummaryBackfill.today();
    if (!v.backupBlockedReason().isEmpty()) return Result.success();
    SummaryBackfill.clearStale429(v, today);
    AiKeys.resync(v);

    String stop = SummaryBackfill.stop(v);
    String stopDay = v.p.getString(SummaryBackfillPolicy.PREF_STOP_DAY, "");
    int count = SummaryBackfill.todayCount(v.p, today);
    if (!SummaryBackfillPolicy.canRun(true, false, true, stop, stopDay, today, count))
      return Result.success();

    String engine =
        SummaryBackfillPolicy.pickEngine(
            AiKeys.priority(v.p), AiKeys.enabledSet(v.p), AiKeys.available(v));
    if (engine.isEmpty() || !AiKeys.ready(v, engine)) return Result.success();
    String secret = AiKeys.get(v, engine);
    if (secret.isEmpty()) return Result.success();
    if (!AiGuard.autoTranscribeAllowed(
        false, v.online(), engine, AiKeys.on(v.p, engine), AiKeys.has(v, engine)))
      return Result.success();

    if (!SummaryBackfill.LOCK.tryLock()) return Result.success();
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

      List<TxtFile> txts = new ArrayList<>();
      for (JSONObject month : months) {
        if (!stillActive()) return Result.success();
        for (JSONObject o : d.list(month.getString("id"), "")) {
          if (Drive.DIR.equals(o.optString("mimeType", ""))) continue;
          String name = o.optString("name", "");
          if (!name.toLowerCase(Locale.ROOT).endsWith(".txt")) continue;
          String id = o.optString("id", "");
          if (id.isEmpty()) continue;
          txts.add(new TxtFile(id, name, signature(o), modified(o)));
        }
      }
      // 방금 만들어진 파일(Deepgram 배치가 막 쓴 자리 표시 등)부터 먼저 본다.
      txts.sort(Comparator.comparingLong((TxtFile t) -> t.modified).reversed());

      Set<String> seen = SummaryBackfill.loadSeen(c);
      String owner = v.owner();
      Map<String, PendingEdits.Item> pending = PendingQueue.map(c, owner);
      long now = System.currentTimeMillis();
      int budget =
          SummaryBackfillPolicy.allowedThisRun(
              SummaryBackfillPolicy.remaining(count), SummaryBackfillPolicy.MAX_PER_RUN);
      int done = 0, checked = 0;
      boolean retry = false;
      List<String> learned = new ArrayList<>();

      for (TxtFile t : txts) {
        if (done >= budget || checked >= SCAN_CHECK_LIMIT || !stillActive()) break;
        if (seen.contains(t.signature)) continue;
        if (SummaryBackfill.skipped(v.p, t.id, now)) continue;
        // 로컬에서 고친 내용이 아직 Drive에 올라가지 않았으면 절대 덮어쓰지 않는다.
        if (pending.containsKey(t.id)) continue;
        checked++;
        String prefix;
        try {
          prefix = d.readPrefix(t.id, PREFIX_BYTES);
        } catch (Exception e) {
          if (Continuous.transientError(e)) {
            retry = true;
            break;
          }
          continue;
        }
        if (!SummaryBackfillPolicy.summaryNeedsFill(prefix)) {
          learned.add(t.signature);
          continue;
        }
        lastNewSignature = null;
        String outcome = processOne(d, t, engine, secret, today);
        if ("stop".equals(outcome)) {
          SummaryBackfill.appendSeen(c, learned);
          return Result.success();
        }
        if ("done".equals(outcome)) {
          done++;
          learned.add(t.signature);
          if (lastNewSignature != null && !lastNewSignature.isEmpty())
            learned.add(lastNewSignature);
          if (done < budget && !cooldown()) break;
        } else if ("valid".equals(outcome)) {
          learned.add(t.signature);
        }
        // "skip"(하루 건너뜀)·"retry"(변경 겹침)는 장부에 남기지 않아 다음에 다시 본다.
      }
      SummaryBackfill.appendSeen(c, learned);
      return retry ? Result.retry() : Result.success();
    } catch (Exception e) {
      if (Continuous.transientError(e)) return Result.retry();
      return Result.success();
    } finally {
      drive = null;
      SummaryBackfill.LOCK.unlock();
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

  // 항목 하나 처리.
  // "done"(요약 채움) / "valid"(이미 유효) / "skip"(오류로 하루 건너뜀) / "retry"(변경 겹침) / "stop"(429·401).
  String processOne(Drive d, TxtFile t, String engine, String secret, String today) {
    String owner = v.owner();
    try {
      if (!stillActive()) return "stop";
      if (PendingQueue.find(c, owner, t.id) != null) return "retry";
      long stamp = EditStamp.get(c, t.id);
      String raw = d.read(t.id);
      if (!stillActive()) return "stop";
      if (!SummaryBackfillPolicy.needsSummary(raw)) return "valid";
      String transcript = SummaryBackfillPolicy.transcriptForAi(raw);
      if (transcript.isEmpty()) return "valid";

      String system = SummaryBackfillPolicy.systemPrompt(PromptStore.get(c));
      String reply;
      try {
        reply = SummaryBackfill.ask(engine, secret, system, transcript);
      } catch (Exception e) {
        String kind = SummaryBackfillPolicy.stopOnError(String.valueOf(e.getMessage()));
        if (!kind.isEmpty()) {
          SummaryBackfill.markStop(v, kind, today);
          v.log(
              "빈 요약 채우기 중단 · "
                  + (SummaryBackfillPolicy.STOP_429.equals(kind) ? "429 한도" : "인증 오류 · 키 확인"));
          return "stop";
        }
        throw e;
      }
      if (!stillActive()) return "stop";
      String summary = SummaryBackfillPolicy.parseReply(reply);
      if (summary.isEmpty()) throw new IOException("empty");

      // 응답을 기다리는 동안 사용자가 이 파일을 직접 고쳤으면 덮어쓰지 않는다.
      if (SummaryBackfillPolicy.skipForLocalEdit(
          PendingQueue.find(c, owner, t.id) != null, stamp, EditStamp.get(c, t.id)))
        return "retry";
      if (!AiKeys.ready(v, engine)) return "stop";
      if (!AiGuard.autoTranscribeAllowed(
          SummaryBackfill.localOnly(v),
          v.online(),
          engine,
          AiKeys.on(v.p, engine),
          AiKeys.has(v, engine))) return "stop";

      // 업로드 직전에 Drive 원문을 다시 읽어 그 사이 바뀌지 않았는지 확인한다.
      String latest = d.read(t.id);
      if (SummaryBackfillPolicy.skipForLocalEdit(
          PendingQueue.find(c, owner, t.id) != null, stamp, EditStamp.get(c, t.id)))
        return "retry";
      if (!latest.equals(raw)) return "retry";
      if (!SummaryBackfillPolicy.needsSummary(latest)) return "valid";

      String next = SummaryBackfillPolicy.replaceSummary(latest, summary);
      if (next.equals(latest)) return "valid";
      // 구분선과 그 아래 대화가 한 글자도 바뀌지 않았는지 확인한 뒤에만 올린다.
      if (!SummaryBackfillPolicy.bodyOf(next).equals(SummaryBackfillPolicy.bodyOf(latest)))
        throw new IOException("body");

      // 새 .txt를 만들지 않고 기존 Drive 파일 ID를 그 자리에서 바꾸고,
      // 올린 뒤 같은 ID의 내용을 다시 읽어 확인한다(Drive.replaceText).
      d.replaceText(t.id, latest, next);
      JSONObject meta = null;
      try {
        meta = d.meta(t.id);
      } catch (Exception ignored) {
      }
      if (meta != null) lastNewSignature = signature(meta);
      SummaryBackfill.updateLocalCache(c, owner, t.id, t.name, next, meta);
      SummaryBackfill.markDone(v, t.id, today);
      v.log("빈 요약 채우기 · " + t.name + " · " + summary);
      return "done";
    } catch (Exception e) {
      SummaryBackfill.markSkip(v, t.id, System.currentTimeMillis() + DAY);
      v.log("빈 요약 채우기 건너뜀 · " + t.name + " · " + SpeechEngines.explain(e));
      return "skip";
    }
  }

  // 항목 사이 냉각(15초). 그동안에도 끄기·조건 이탈·중단 신호를 살핀다.
  boolean cooldown() {
    long end = System.currentTimeMillis() + SummaryBackfillPolicy.COOLDOWN_MS;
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

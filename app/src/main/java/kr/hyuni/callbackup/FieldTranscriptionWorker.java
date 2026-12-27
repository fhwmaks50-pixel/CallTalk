package kr.hyuni.callbackup;

import android.content.Context;
import androidx.work.*;
import java.io.File;
import java.util.concurrent.TimeUnit;

/** 녹음 하나에 하나의 영속 작업. 원문과 인증 정보는 작업 데이터에 넣지 않는다. */
public final class FieldTranscriptionWorker extends Worker {
  public FieldTranscriptionWorker(Context c, WorkerParameters params) { super(c, params); }

  static String job(String id) { return "field-full-" + id; }

  static void enqueue(Context c, String id, File audio, String draft) {
    Vault v = new Vault(c);
    String engine = AiKeys.firstReady(v);
    if (NewCallPipeline.isLocalOnly(v) || !AiKeys.ready(v, engine) || LocalStore.deleted(c, id)) return;
    String signature = LocalStore.signature(audio);
    if (signature.isEmpty()) return;
    Data data = new Data.Builder().putString("id", id).putString("source", signature)
        .putString("base", Briefing.fingerprint(draft))
        .putString("account", PendingQueue.accountTag(v.owner()))
        .putString("engine", engine).putLong("revision", v.p.getLong("revision_" + engine, 0)).build();
    OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(FieldTranscriptionWorker.class)
        .setInputData(data).setConstraints(new Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build();
    WorkManager.getInstance(c).enqueueUniqueWork(job(id), ExistingWorkPolicy.KEEP, request);
  }

  @Override public Result doWork() {
    Context c = getApplicationContext();
    Vault v = new Vault(c);
    Data data = getInputData();
    String id = data.getString("id"), engine = data.getString("engine");
    if (id == null || engine == null || LocalStore.deleted(c, id) || NewCallPipeline.isLocalOnly(v)
        || !PendingQueue.accountTag(v.owner()).equals(data.getString("account"))
        || !AiKeys.ready(v, engine) || v.p.getLong("revision_" + engine, 0) != data.getLong("revision", -1))
      return Result.success();
    if (!FullRetranscribe.RUNNING.add(id)) return Result.retry();
    Recorder.notifyChanged();
    try {
      String before = LocalStore.read(c, id);
      if (!Briefing.fingerprint(before).equals(data.getString("base"))) return Result.success();
      for (org.json.JSONObject row : Recordings.checkedItems(Recordings.indexFile(c))) {
        if (!id.equals(row.optString("id")) || row.optBoolean("localOnly") || row.optBoolean("imported")) continue;
        File file = new File(row.optString("path"));
        if (!file.canRead()) return retryOrStop(v);
        if (!LocalStore.signature(file).equals(data.getString("source"))) return Result.success();
        if (isStopped()) return Result.retry();
        if (!FullRetranscribe.run(c, id, file, before, engine)) return retryOrStop(v);
      }
      return Result.success();
    } catch (Exception unavailable) {
      return retryOrStop(v);
    } finally {
      FullRetranscribe.RUNNING.remove(id);
      Recorder.notifyChanged();
    }
  }

  private Result retryOrStop(Vault v) {
    if (FullRetranscribe.retryable(getRunAttemptCount())) return Result.retry();
    v.log("전체 전사 실패 · 원음과 초안을 보존했어요. 녹음방에서 다시 정리할 수 있어요.");
    return Result.failure();
  }
}

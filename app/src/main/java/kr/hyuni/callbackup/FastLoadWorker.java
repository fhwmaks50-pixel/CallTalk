package kr.hyuni.callbackup;

import android.content.*;
import android.os.SystemClock;
import androidx.work.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.json.*;

// 빠른 로딩(전사 미리 받기) 작업자.
// Drive(또는 InboxCache)의 전사 완료 .txt 가운데 영구 저장소(filesDir/transcripts)에 없는 버전만
// 최신순으로 조금씩 내려받아 둔다.
// - 'Wi-Fi에서만' ON이면 Wi-Fi(UNMETERED), OFF면 인터넷 연결(CONNECTED) + 배터리 부족 아님 제약.
// - 1회 실행당 MAX_PER_RUN 건(또는 시간) 상한을 두고, 남은 건은 다음 실행이 이어받는다.
// - 현장 녹음(Recordings.isRecordedEntry)은 제외하고, 4MB 초과 파일은 받지 않는다.
// - 빠른 로딩을 끄면 지금 실행과 예약된 실행이 함께 취소된다(isStopped).
public final class FastLoadWorker extends Worker {
  // 한 실행이 WorkManager 실행 한도(10분)를 넘기지 않도록 스스로 멈추는 시간 상한.
  static final long RUN_BUDGET_MS = 8 * 60_000L;
  // GC: 이 시간보다 오래된 것만 정리한다(방금 편집·저장 중인 파일 보호).
  static final long GC_STALE_PREVIEW_MS = 10 * 60_000L;
  static final long GC_STALE_TMP_MS = 60 * 60_000L;
  static final String TXT_TOO_LARGE = "too large";

  final Context c;
  final Vault v;
  volatile Drive drive;

  public FastLoadWorker(Context context, WorkerParameters params) {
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

  // 작업 도중에도 사용자가 끄거나 로컬 전용으로 바꾸거나 로그아웃하면 바로 멈춘다.
  boolean stillActive() {
    return !isStopped()
        && FastLoad.enabled(v.p)
        && FastLoad.networkAllowed(v)
        && !v.owner().isEmpty();
  }

  @Override
  public Result doWork() {
    if (!FastLoad.enabled(v.p)) return Result.success();
    if (FastLoad.localOnly(v)) return Result.success();
    final String owner = v.owner();
    if (owner.isEmpty()) return Result.success();
    if (!FastLoad.LOCK.tryLock()) return Result.success();
    try {
      if (!stillActive()) return Result.success();
      v.p.edit().putBoolean(FastLoad.PREF_RUNNING, true).apply();

      Set<String> recordedNames = Recordings.driveAudioIds(c, owner);
      Set<String> stored = TranscriptStore.versions(c.getFilesDir());
      Set<String> skipSet = FastLoad.skipVersions(v.p);
      List<InboxCache.Item> items =
          InboxCache.load(new File(c.getFilesDir(), "inbox_cache.json"), owner);
      items.removeIf(item -> Recordings.recordedAudio(recordedNames, item.audio) || DriveTranscripts.audioOnlyId(item.id));
      List<InboxCache.Item> pending =
          FastLoadPolicy.pending(items, stored, java.util.Collections.emptySet(), skipSet);
      Drive d = null;
      if (pending.isEmpty() && items.isEmpty()) {
        // 목록 캐시가 아직 없으면 Drive 폴더를 직접 훑어 전사 완료 .txt 를 모은다.
        d = new Drive(c, null, this::stillActive);
        drive = d;
        items = driveItems(d, recordedNames);
        pending = FastLoadPolicy.pending(items, stored, java.util.Collections.emptySet(), skipSet);
      }

      final int storedBefore = FastLoadPolicy.storedCount(items, stored, java.util.Collections.emptySet());
      final int total = storedBefore + pending.size();
      FastLoad.markProgress(v, storedBefore, total, true);

      final int cap = FastLoadPolicy.takeCount(pending.size());
      final long deadline = SystemClock.elapsedRealtime() + RUN_BUDGET_MS;
      int done = 0, skipped = 0, storedNow = storedBefore;
      boolean retry = false;
      for (InboxCache.Item it : pending) {
        if (done >= cap || !stillActive()) break;
        if (SystemClock.elapsedRealtime() > deadline) break;
        // 예전 cacheDir 에 이미 받아 둔 전사는 네트워크 없이 영구 저장소로 승격한다.
        if (TranscriptStore.promote(c.getFilesDir(), c.getCacheDir(), it.version)) {
          done++;
          storedNow++;
          continue;
        }
        if (FastLoad.skipped(v.p, it.version)) {
          skipped++;
          continue;
        }
        try {
          if (d == null) {
            d = new Drive(c, null, this::stillActive);
            drive = d;
          }
          String text = d.read(it.id); // Drive.MAX_TEXT(4MB) 상한 안에서만 받는다
          if (!stillActive()) break;
          byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
          if (bytes.length > FastLoadPolicy.MAX_BYTES) {
            FastLoad.markSkip(v, it.version);
            skipped++;
            continue;
          }
          if (!sha256(bytes).equalsIgnoreCase(it.version)) {
            // 목록의 버전과 지금 내용이 다르다(바뀌었거나 체크섬 없음). 다음 목록 동기화 뒤 새 버전으로 받는다.
            FastLoad.markSkip(v, it.version);
            skipped++;
            continue;
          }
          if (!TranscriptStore.save(c.getFilesDir(), it.version, bytes)) {
            retry = true;
            break;
          }
          done++;
          storedNow++;
          if (done % 10 == 0) FastLoad.markProgress(v, storedNow, total, true);
        } catch (Exception e) {
          String msg = String.valueOf(e.getMessage());
          // 취소(토글 OFF·로그아웃·정지)나 OkHttp의 "Canceled"는 건너뛰기로 남기지 않고 루프를 멈춘다.
          if (FastLoadPolicy.shouldAbortDownload(stillActive() && !isStopped(), msg)) break;
          if (FastLoadPolicy.authError(msg)) {
            retry = true;
            break;
          }
          if (TXT_TOO_LARGE.equals(msg) || msg.startsWith("HTTP 404")) {
            FastLoad.markSkip(v, it.version);
            skipped++;
            continue;
          }
          if (Continuous.transientError(e)) {
            retry = true;
            break;
          }
          FastLoad.markSkip(v, it.version);
          skipped++;
        }
      }

      // 중간에 건너뛴 항목은 total 에서 빼, 저장된 수와 같아지면 '완료' 상태로 수렴하게 한다.
      int target = FastLoadPolicy.totalAfterRun(total, skipped, storedNow);
      if (FastLoadPolicy.complete(storedNow, target, retry)) FastLoad.markDone(v, storedNow, target);
      else FastLoad.markProgress(v, storedNow, target, false);
      boolean active = stillActive();
      boolean more = active && !retry && FastLoadPolicy.hasMore(pending.size(), skipped, done);
      if (more) FastLoad.continueWork(c, v); // 남은 건은 다음 실행이 이어받는다
      // 정상 완료(취소·재시도 아님)이고 아직 활성일 때만 오래된 미리보기·임시 파일을 정리한다(GC).
      if (active && !retry) gcStalePreviews(owner);
      return retry ? Result.retry() : Result.success();
    } catch (Exception e) {
      if (FastLoadPolicy.authError(e.getMessage()) || Continuous.transientError(e)) return Result.retry();
      return Result.success();
    } finally {
      drive = null;
      v.p.edit().putBoolean(FastLoad.PREF_RUNNING, false).apply();
      FastLoad.LOCK.unlock();
    }
  }

  // 목록 캐시(inbox_cache)에 없는 오래된 미리보기와 오래된 *.tmp 를 정리한다(GC).
  // 목록 캐시가 비어 있거나(아직 동기화 전) 버전이 하나도 없으면 잘못 지우지 않도록 건너뛴다.
  int gcStalePreviews(String owner) {
    try {
      List<InboxCache.Item> cacheItems =
          InboxCache.load(new File(c.getFilesDir(), "inbox_cache.json"), owner);
      if (cacheItems.isEmpty()) return 0;
      Set<String> keep = FastLoadPolicy.versionsOf(cacheItems);
      if (keep.isEmpty()) return 0;
      return TranscriptStore.gc(
          c.getFilesDir(),
          c.getCacheDir(),
          keep,
          System.currentTimeMillis(),
          GC_STALE_PREVIEW_MS,
          GC_STALE_TMP_MS);
    } catch (Exception ignored) {
      return 0;
    }
  }

  static String sha256(byte[] bytes) {
    try {
      return Vault.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (Exception e) {
      return "";
    }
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

  // InboxCache 가 비어 있을 때 Drive 폴더의 전사 완료 .txt 목록을 직접 모은다.
  List<InboxCache.Item> driveItems(Drive d, Set<String> recordedNames) throws Exception {
    List<InboxCache.Item> out = new ArrayList<>();
    String rootId = d.folder("root", Drive.ROOT, false);
    if (rootId == null) return out;
    List<JSONObject> months = new ArrayList<>();
    for (JSONObject m : d.list(rootId, "mimeType='" + Drive.DIR + "'"))
      if (m.optString("name", "").matches("\\d{4}-\\d{2}")) months.add(m);
    months.sort(Comparator.comparing((JSONObject o) -> o.optString("name", "")).reversed());
    for (JSONObject month : months) {
      if (!stillActive()) break;
      for (JSONObject o : d.list(month.getString("id"), "")) {
        if (Drive.DIR.equals(o.optString("mimeType", ""))) continue;
        String name = o.optString("name", "");
        if (!name.toLowerCase(Locale.ROOT).endsWith(".txt")) continue;
        String id = o.optString("id", "");
        String version = o.optString("sha256Checksum", "");
        long size = o.optLong("size", 0);
        if (id.isEmpty() || !TranscriptStore.validVersion(version)) continue;
        if (size > FastLoadPolicy.MAX_BYTES) continue;
        JSONObject properties = o.optJSONObject("appProperties");
        String audio = properties == null ? "" : properties.optString("audioId");
        if (Recordings.recordedAudio(recordedNames, audio)) continue;
        long date = recorded(o);
        out.add(
            new InboxCache.Item(
                id, name, Transcript.contact(name), audio, size, version, date, "", date, ""));
      }
    }
    return out;
  }
}

package kr.hyuni.callbackup;

import android.content.*;
import android.os.SystemClock;
import androidx.work.*;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;
import okhttp3.*;
import org.json.*;

public final class Backup extends Worker {
  static final ReentrantLock lock = new ReentrantLock();
  final Vault v;
  final SharedPreferences p;
  volatile Drive drive;
  static volatile Backup running;
  static final String START = "run13", WATCH = "watch13", MANUAL = "manual13";
  static final Constraints INTERNET =
      new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();

  // WorkManager constraints mirror the user's backup conditions (Wi-Fi/mobile, charging, low battery).
  static Constraints constraints(Vault v) {
    BackupPolicy.Settings s = v.backupPolicy();
    Constraints.Builder b =
        new Constraints.Builder()
            .setRequiredNetworkType(s.wifiOnly ? NetworkType.UNMETERED : NetworkType.CONNECTED);
    if (s.chargeOnly) b.setRequiresCharging(true);
    if (s.minBattery > 0) b.setRequiresBatteryNotLow(true);
    return b.build();
  }

  // Applies changed backup conditions right away by re-enqueuing with fresh constraints.
  static void reschedule(Vault v) {
    WorkManager w = WorkManager.getInstance(v.c);
    w.cancelUniqueWork(START);
    w.cancelUniqueWork(WATCH);
    schedule(v);
  }
  long generation;

  boolean permitted() {
    return Continuous.allowed(v.enabled(), v.generation(), generation, isStopped());
  }

  void abort() {
    Drive d = drive;
    if (d != null) d.http.dispatcher().cancelAll();
  }

  @Override
  public void onStopped() {
    abort();
    super.onStopped();
  }

  String root;
  final Map<String, String> months = new HashMap<>();

  public Backup(Context c, WorkerParameters params) {
    super(c, params);
    v = new Vault(c);
    p = v.p;
  }

  static void schedule(Vault v) {
    WorkManager w = WorkManager.getInstance(v.c);
    if (!v.p.getBoolean("legacyCleared13", false)) {
      for (String old : new String[] {"watch", "chargeStart", "now"}) w.cancelUniqueWork(old);
      v.p.edit().putBoolean("legacyCleared13", true).apply();
    }
    if (!v.enabled() || v.owner().isEmpty()) {
      for (String job : new String[] {START, WATCH, MANUAL}) w.cancelUniqueWork(job);
      return;
    }
    Data d = new Data.Builder().putLong("generation", v.generation()).build();
    w.enqueueUniquePeriodicWork(
        WATCH,
        ExistingPeriodicWorkPolicy.UPDATE,
        new PeriodicWorkRequest.Builder(Backup.class, 15, TimeUnit.MINUTES)
            .setConstraints(constraints(v))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .setInputData(d)
            .build());
    w.enqueueUniqueWork(
        START,
        ExistingWorkPolicy.KEEP,
        new OneTimeWorkRequest.Builder(Backup.class)
            .setConstraints(constraints(v))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .setInputData(d)
            .build());
  }

  static void now(Vault v, String manual) {
    if (!v.enabled()) return;
    Data d =
        new Data.Builder()
            .putLong("generation", v.generation())
            .putString("manual", manual)
            .build();
    WorkManager.getInstance(v.c)
        .enqueueUniqueWork(
            MANUAL,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            new OneTimeWorkRequest.Builder(Backup.class)
                .setConstraints(INTERNET)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .setInputData(d)
                .build());
  }

  static synchronized void setEnabled(Vault v, boolean on) {
    if (on && LocalModeLocks.locked(v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false)))
      return;
    if (v.enabled() == on) return;
    v.p
        .edit()
        .putBoolean("continuous13", on)
        .putLong("runGeneration", v.generation() + 1)
        .putString("progress", on ? "백업 시작 대기" : "자동 백업 꺼짐")
        .commit();
    Backup current = running;
    if (!on && current != null) current.abort();
    schedule(v);
    v.log(on ? "자동 백업 켜짐" : "자동 백업 정지 · 진행 위치 보존");
  }

  Transfer transfer;
  long authorized, cutoff;
  int checked, failures, uploaded, deleted;
  BackupNotice notice;
  int total;
  final Map<String, Map<String, List<Archive.Remote>>> index = new HashMap<>();

  List<Archive.Remote> candidates(String parent, String name) throws Exception {
    if (!index.containsKey(parent)) {
      Map<String, List<Archive.Remote>> items = new HashMap<>();
      for (JSONObject j : drive.list(parent, "")) {
        if (!j.has("size") || j.optLong("size") <= 0) continue;
        Archive.Remote r = Drive.remote(j);
        items.computeIfAbsent(r.name(), x -> new ArrayList<>()).add(r);
      }
      index.put(parent, items);
    }
    return index.get(parent).computeIfAbsent(name, x -> new ArrayList<>());
  }

  void connect() throws Exception {
    Drive next = new Drive(v.c, null, this::permitted);
    if (drive != null && !next.owner.equals(drive.owner)) throw new IOException("login");
    drive = next;
    transfer = new Transfer(drive.http, drive.token);
    authorized = SystemClock.elapsedRealtime();
  }

  void notifyRun(String detail) {
    if (notice != null && permitted()) notice.update(checked, total, uploaded, failures, detail);
  }

  static final long DAY = 86400000L;

  boolean active() {
    return permitted() && drive.owner.equals(v.owner());
  }

  // Waits between inline retries while honouring the stop switch and login state.
  // Returns 0 when the wait finished, 1 when stopped/disabled, 2 when the connection is inactive.
  int pauseBeforeRetry(long waitMs) {
    long end = SystemClock.elapsedRealtime() + waitMs;
    while (true) {
      if (!permitted()) return 1;
      if (!active()) return 2;
      long left = end - SystemClock.elapsedRealtime();
      if (left <= 0) return 0;
      try {
        Thread.sleep(Math.min(250L, left));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return permitted() ? 2 : 1;
      }
    }
  }

  Result stopForAuth(File f, Exception e) {
    String msg = f.getName() + " · " + Vault.error(e) + " · 원본 유지";
    v.log(msg);
    error(msg, e);
    progress(msg);
    return Result.success();
  }

  String key(File f) {
    return Vault.key(drive.owner, f, f.length(), f.lastModified());
  }

  // 사용자가 통화를 삭제했을 때, 폰에 남은 같은 원본을 자동 백업이 다시 올리지 않도록 보관 표시를 남긴다.
  // 파일 내용·수정시각이 바뀌면 key가 달라지므로 새 녹음·바뀜 파일은 평소처럼 백업된다.
  static final String PREF_DELETED = "deletedCallKeys";
  // deletedCallKeys 집합의 읽기-수정-쓰기(getStringSet → 복사 → putStringSet)를 한 번에 하나씩만 돌린다.
  private static final Object DELETED_KEYS_LOCK = new Object();
  static final int MAX_DELETED_KEYS = 5000;

  // 삭제 키 집합에 새 키를 넣고, 상한을 넘으면 가장 오래된 키부터 정리한다(순수 함수 — 단위 테스트 대상).
  static Set<String> addDeletedKey(Set<String> existing, String key, int max) {
    LinkedHashSet<String> keys = new LinkedHashSet<>();
    if (existing != null) keys.addAll(existing);
    if (key != null && !key.isEmpty()) {
      keys.remove(key);
      keys.add(key);
    }
    int limit = Math.max(1, max);
    while (keys.size() > limit) {
      Iterator<String> it = keys.iterator();
      it.next();
      it.remove();
    }
    return keys;
  }

  static boolean suppressed(Vault v, String k, File file) {
    if (v == null || k == null || k.isEmpty()) return false;
    try {
      synchronized (DELETED_KEYS_LOCK) {
        Set<String> keys = v.p.getStringSet(PREF_DELETED, Collections.emptySet());
        if (keys == null || !keys.contains(k)) return false;
        String digest = v.ledger(k).getString("deletedDigest" + k, "");
        if (digest.isEmpty()) return true;
        try { return digest.equals(Vault.hash(file)); }
        catch (Exception unreadable) { return true; }
      }
    } catch (Exception e) {
      return false;
    }
  }

  static void suppressReupload(Context c, String owner, File f) {
    if (c == null || owner == null || owner.isEmpty() || f == null || !f.isFile()) return;
    try {
      Vault v = new Vault(c);
      String k = Vault.key(owner, f, f.length(), f.lastModified());
      String deletedDigest = Vault.hash(f);
      if (!v.ledger(k).edit().putString("deletedDigest" + k, deletedDigest).commit()) return;
      synchronized (DELETED_KEYS_LOCK) {
        Set<String> current = v.p.getStringSet(PREF_DELETED, Collections.emptySet());
        boolean had = current != null && current.contains(k);
        if (!had) {
          Set<String> keys = addDeletedKey(current, k, MAX_DELETED_KEYS);
          v.p.edit().putStringSet(PREF_DELETED, keys).commit();
        }
      }
      v.ledger(k)
          .edit()
          .remove("acceptedAt" + k)
            .remove("hold" + k)
          .remove("gemPending" + k)
          .remove("autoPending" + k)
          .remove("txtId" + k)
          .remove("skipAuto" + k)
          .apply();
    } catch (Exception ignored) {
    }
  }

  void recovered() {
    if (p.getBoolean("reconnecting", true))
      p.edit().remove("lastError").remove("reconnecting").apply();
  }

  void error(String msg, Exception e) {
    p.edit()
        .putString("lastError", msg)
        .putBoolean("reconnecting", Continuous.transientError(e))
        .apply();
  }

  long enabledAt() {
    return p.getLong("geminiAt", p.getLong("enabled", 0));
  }

  void progress(String msg) {
    if (permitted()) p.edit().putString("progress", msg).apply();
  }

  public Result doWork() {
    generation = getInputData().getLong("generation", -1);
    if (!permitted()) return Result.success();
    if (v.owner().isEmpty()) {
      progress("로그인 필요");
      return Result.success();
    }
    if (!lock.tryLock()) return Result.retry();
    running = this;
    String stage = "설정 저장";
    try {
      if (!permitted()) return Result.success();
      AiKeys.resync(v);
      stage = "백업 알림 시작";
      notice = new BackupNotice(v.c);
      setForegroundAsync(notice.foreground()).get(30, TimeUnit.SECONDS);
      stage = "설정 저장";
      cutoff = p.getLong("archiveStart", 0);
      if (cutoff == 0) {
        cutoff = System.currentTimeMillis();
        if (!p.edit().putLong("archiveStart", cutoff).commit()) throw new IOException();
      }
      String manual = getInputData().getString("manual");
      if (manual == null) {
        String blocked = v.backupBlockedReason();
        if (!blocked.isEmpty()) {
          progress("백업 조건 대기 · " + blocked);
          return Result.retry();
        }
      }
      stage = "녹음 폴더 검사";
      progress("녹음 폴더 확인 중");
      List<File> files = v.files();
      if (!permitted()) return Result.success();
      if (v.scanErrors > 0) v.log("폴더·파일 권한 오류 " + v.scanErrors + "건");
      if (files.isEmpty()) {
        progress("녹음 없음 · 폴더와 권한 확인");
        return Result.success();
      }
      stage = "Google 계정 인증";
      progress(stage + " 중");
      connect();
      if (p.contains("lastError")) {
        drive.list("root", "mimeType='" + Drive.DIR + "' and name=" + Drive.quote(Drive.ROOT));
        recovered();
      }
      // 공유된 백업 폴더에는 새 녹음·전사문이 자동 업로드되지 않게 한다(명시적 허용 전까지).
      if (!p.getBoolean("allowSharedBackup", false)) {
        stage = "백업 폴더 공유 확인";
        String rootId = drive.folder("root", Drive.ROOT, false);
        if (rootId != null) {
          if (!drive.shareAllowed(rootId)) {
            String msg = "백업 폴더가 다른 사람과 공유되어 있어요 · 공유를 해제하거나 환경 설정에서 허용해 주세요";
            progress(msg);
            v.log(msg);
            return Result.retry();
          }
        }
      }
      stage = "백업 대상 분류";
      progress(stage + " 중");

      long now = System.currentTimeMillis();
      Map<File, Long> order = new HashMap<>();
      for (File f : files) {
        if (!permitted()) return Result.success();
        String k = key(f);
        // 사용자가 삭제한 통화(폰 원본이 남아 있어도)는 다시 올리지 않는다.
        if (suppressed(v, k, f)) continue;
        if (manual == null && v.ledger(k).getBoolean("attemptLimit" + k, false)) continue;
        if (v.ledger(k).contains("partialText" + k)) {
          String partialId = v.ledger(k).getString("partialText" + k, "");
          String updated;
          try { updated = drive.read(partialId); }
          catch (IOException unavailable) { continue; }
          if (Gemini.partial(updated) || !Continuous.formatted(updated)) continue;
          if (!v.ledger(k).edit().remove("partialText" + k).commit()) continue;
        }
        // 사용자가 전사를 끈 경우에만 기존 보류를 해제한다. 키 읽기 실패는 일시 중단이다.
        if (v.ledger(k).getBoolean("hold" + k, false) && !transcriptionConfigured()) {
          releaseHold(k, "엔진 꺼짐");
        }
        if (manual != null) {
          if (manual.equals(k)) order.put(f, 0L);
          continue;
        }
        if (now - f.lastModified() < 120000 || v.ledger(k).getLong("retry" + k, 0) > now) continue;
        long since = v.ledger(k).getLong("ok" + k, 0);
        boolean known = v.ledger(k).contains("digest" + k) && since > 0;
        boolean pendingAuto =
            !AiKeys.firstReady(v).isEmpty() && aiStop(p, Vault.today()).isEmpty()
                && (v.ledger(k).getBoolean("hold" + k, false)
                    || v.ledger(k).contains("gemPending" + k)
                    || v.ledger(k).contains("autoPending" + k));
        if (known && !pendingAuto && !due(f, since, k) && v.ledger(k).getLong("audit" + k, 0) > now)
          continue;
        long attempt = v.ledger(k).getLong("attempt" + k, 0);
        order.put(
            f,
            v.ledger(k).contains("partial" + k) && !v.ledger(k).contains("retry" + k)
                ? Long.MIN_VALUE + attempt
                : attempt);
      }
      files.removeIf(f -> !order.containsKey(f));
      files.sort(Comparator.comparingLong(order::get));
      total = files.size();
      stage = "연속 백업";
      BackupRetry.Tracker streak = new BackupRetry.Tracker();

      for (File f : files) {
        if (!active()) {
          progress("중단 · 진행 위치 저장");
          return Result.retry();
        }
        if (manual == null) {
          String blockedNow = v.backupBlockedReason();
          if (!blockedNow.isEmpty()) {
            progress("백업 조건 대기 · " + blockedNow);
            return Result.retry();
          }
        }
        if (SystemClock.elapsedRealtime() - authorized >= 45 * 60 * 1000L) connect();
        String k = key(f);
        if (manual != null && !manual.equals(k)) continue;
        progress("처리 " + checked + " / " + total + " · " + f.getName());
        notifyRun("원본 확인 중");
        v.ledger(k).edit().putLong("attempt" + k, System.currentTimeMillis()).apply();
        Exception failure = null;
        try {
          process(f, k, manual != null);
        } catch (Exception e) {
          if (!permitted()) return Result.success();
          if (!active()) {
            progress("중단 · 이어올리기 대기");
            return Result.retry();
          }
          if (Continuous.authRequired(e)) return stopForAuth(f, e);
          failure = e;
          // v1.2.2: AI 한도(429)·인증 오류(401/403)는 인라인 재시도하지 않는다.
          // 실제로 AI 중단이 기록된 경우(autoTranscribe 안 noteAiStopIfAny)에만 해당해,
          // Drive API 의 HTTP 403/429 는 예전처럼 인라인 재시도를 거친다.
          String quota = providerStop(e);
          boolean aiQuota = !quota.isEmpty() && !aiStop(p, Vault.today()).isEmpty();
          if (aiQuota) {
            // 인라인 재시도 생략
          } else if (Continuous.transientError(e)) {
            // Retry the same file inline with short waits, then move on to the next file
            // instead of aborting the whole queue and waiting for WorkManager backoff.
            for (int retry = 0; retry < BackupRetry.retries(); retry++) {
              progress(
                  "자동 재시도 "
                      + (retry + 1)
                      + "/"
                      + BackupRetry.retries()
                      + " · "
                      + f.getName()
                      + " · "
                      + Vault.error(failure));
              notifyRun("자동 재시도 대기");
              int state = pauseBeforeRetry(BackupRetry.delayMs(retry));
              if (state == 1) return Result.success();
              if (state == 2) {
                progress("중단 · 이어올리기 대기");
                return Result.retry();
              }
              try {
                process(f, k, manual != null);
                failure = null;
                break;
              } catch (Exception again) {
                if (!permitted()) return Result.success();
                if (!active()) {
                  progress("중단 · 이어올리기 대기");
                  return Result.retry();
                }
                if (Continuous.authRequired(again)) return stopForAuth(f, again);
                failure = again;
                String quotaAgain = providerStop(again);
                if (!quotaAgain.isEmpty() && !aiStop(p, Vault.today()).isEmpty()) break;
                if (!Continuous.transientError(again)) break;
              }
            }
          }
        }
        if (failure == null) {
          streak.reset();
          if (failures == 0) p.edit().remove("lastError").remove("reconnecting").apply();
        } else {
          failures++;
          String quota = providerStop(failure);
          boolean aiQuota = !quota.isEmpty() && !aiStop(p, Vault.today()).isEmpty();
          if (aiQuota) {
            // AI 한도·인증 중단: 같은 파일을 3분 뒤 다시 돌 필요가 없다(autoAiStop 이 다음 날·키 저장까지 막는다).
            streak.reset();
            String qmsg = f.getName() + " · " + Vault.error(failure) + " · 원본 유지";
            v.log(qmsg);
            error(qmsg, failure);
            if (manual != null) progress("AI · " + Vault.error(failure));
          } else if (Continuous.transientError(failure)) {
            v.ledger(k)
                .edit()
                .putLong("retry" + k, BackupRetry.cooldownUntil(System.currentTimeMillis()))
                .commit();
            String msg =
                f.getName()
                    + " · "
                    + Vault.error(failure)
                    + " · "
                    + BackupRetry.cooldownMessage()
                    + " · 원본 유지";
            v.log(msg);
            error(msg, failure);
            if (streak.record(true) || manual != null) {
              progress("네트워크 연결 확인 · 잠시 후 다시 시도 · " + Vault.error(failure));
              return Result.retry();
            }
            progress("다음 파일로 넘어감 · " + Vault.error(failure));
          } else {
            streak.record(false);
            String msg = f.getName() + " · " + Vault.error(failure) + " · 원본 유지";
            v.log(msg);
            error(msg, failure);
            v.ledger(k)
                .edit()
                .putLong(
                    "retry" + k,
                    System.currentTimeMillis()
                        + ("media".equals(failure.getMessage()) ? DAY : 600000))
                .commit();
          }
        }
        checked++;
        notifyRun(checked == total ? "처리 종료" : "다음 녹음 준비");
      }
      String summary =
          "연속 백업 "
              + checked
              + "건 확인 · 업로드 "
              + uploaded
              + " · 삭제 "
              + deleted
              + " · 오류 "
              + (failures + v.scanErrors);
      progress(summary);
      if (checked > 0) v.log(summary);
      return Result.success();
    } catch (Exception e) {
      if (!permitted()) return Result.success();
      String msg = stage + " · " + Drive.explain(e);
      error(msg, e);
      progress(msg);
      v.log(msg);
      if ("consent".equals(e.getMessage()) || "login".equals(e.getMessage()))
        return Result.success();
      return Result.retry();
    } finally {
      running = null;
      lock.unlock();
    }
  }

  boolean same(File f, long size, long time) throws Exception {
    return f.isFile()
        && f.canRead()
        && f.length() == size
        && f.lastModified() == time
        && f.getCanonicalFile().equals(f)
        && v.allowed(f)
        && active();
  }

  int policy(File f) {
    // Drive가 연결되지 않은 로컬 모드에서는 폰 원본을 절대 지우지 않는다.
    if (LocalModeLocks.locked(v.owner(), p.getBoolean(LocalModeLocks.PREF_LOCAL, false))) return 0;
    if (p.getBoolean("instantAll", false)) return 1;
    int mode = p.getInt("policy", 2);
    return Rules.mode(mode, f.lastModified(), cutoff);
  }

  int days(File f) {
    return Rules.days(p.getInt("policy", 2), p.getInt("days", 7), f.lastModified(), cutoff);
  }

  boolean due(File f, long since, String k) {
    return !v.ledger(k).getBoolean("hold" + k, false)
        && !v.ledger(k).contains("autoPending" + k) && !v.ledger(k).contains("gemPending" + k)
        && Rules.due(policy(f), days(f), since, System.currentTimeMillis());
  }

  void process(File f, String k, boolean manual) throws Exception {
    long size = f.length(), time = f.lastModified(), now = System.currentTimeMillis();
    if (size <= 0 || time <= 0 || now - time < 120000 || !same(f, size, time) || !k.equals(key(f)))
      throw new IOException("changed");
    if (suppressed(v, k, f) || v.ledger(k).getBoolean("attemptLimit" + k, false)) return;
    if (!v.voice(f)) {
      v.ledger(k).edit().putLong("retry" + k, now + DAY).putLong("skip" + k, now + DAY).apply();
      if (manual) v.log("음악·영상 제외");
      return;
    }
    v.ledger(k).edit().remove("skip" + k).remove("retry" + k).apply();
    String hash = Archive.hash(f, this::active);
    if (!same(f, size, time)) throw new IOException("changed");
    String previous = v.ledger(k).getString("id" + k, ""),
        oldHash = v.ledger(k).getString("digest" + k, "");
    long since = v.ledger(k).getLong("ok" + k, 0);
    if (!oldHash.isEmpty() && !oldHash.equals(hash)) {
      v.ledger(k).edit().remove("ok" + k).remove("id" + k).remove("digest" + k).commit();
      throw new IOException("changed");
    }
    String month =
        YearMonth.from(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())).toString();
    if (root == null) root = drive.folder("root", Drive.ROOT, true);
    if (!months.containsKey(month)) months.put(month, drive.folder(root, month, true));
    String parent = months.get(month);
    if (!drive.shareAllowed(parent)) throw new IOException("shared");
    String name = f.getName();
    List<Archive.Remote> matches = new ArrayList<>();
    List<Archive.Remote> indexed = candidates(parent, name);
    for (Archive.Remote r : indexed)
      if (r.size() == size) matches.add(r.digest().isEmpty() ? drive.fetch(r.id()) : r);
    String id = Archive.match(matches, name, parent, size, hash, previous);
    String batch =
        "job" + Vault.key(drive.owner + "\n" + parent + "\n" + hash, new File("/", name), size, 0);
    String reserved = p.getString(batch, "");
    boolean fresh = false;
    JSONObject props = new JSONObject().put("recorded", Long.toString(time));
    if (id == null) {
      if (!previous.isEmpty() && since > 0) {
        // A stale list alone cannot justify replacing an existing verified object.
        try {
          Archive.Remote existing = drive.fetch(previous);
          if (new Archive.Proof(previous, name, parent, size, time, hash, since).valid(existing))
            id = previous;
          else {
            v.ledger(k).edit().remove("ok" + k).remove("id" + k).commit();
            throw new IOException("proof");
          }
        } catch (IOException e) {
          if ("HTTP 404".equals(e.getMessage()))
            v.ledger(k).edit().remove("ok" + k).remove("id" + k).commit();
          throw e;
        }
      }
      if (id == null && !reserved.isEmpty()) {
        try {
          Archive.Remote r = drive.fetch(reserved);
          if (!new Archive.Proof(reserved, name, parent, size, time, hash, 0).valid(r))
            throw new IOException("proof");
          id = reserved;
        } catch (IOException e) {
          long age = now - p.getLong("reservedAt_" + batch, 0);
          if (replaceReservation(e.getMessage(), age)) {
            quarantine(batch);
            reserved = "";
          } else if (!"HTTP 404".equals(e.getMessage())) throw e;
        }
      }
    }
    String auto = AiKeys.firstReady(v);
    boolean autoReady = auto != null && !auto.isEmpty() && !EngineSettings.WHISPER.equals(auto);
    long autoSince = autoReady ? AiKeys.enabledSince(v, auto) : 0;
    // 3초 미만·환각 의심으로 건너뛴 파일은 24시간 뒤 재확인에서도 자동 전사(유료 호출)를 다시 하지 않는다.
    boolean skipAuto = skipForRequest(v.ledger(k).getBoolean("skipAuto" + k, false), manual);
    boolean aiStopped = !aiStop(p, Vault.today()).isEmpty();
    boolean pending = v.ledger(k).getBoolean("hold" + k, false)
        || v.ledger(k).contains("autoPending" + k) || v.ledger(k).contains("gemPending" + k);
    if (!autoReady) autoSince = configuredSince();
    boolean eligible = time > cutoff && Rules.eligible(autoSince, time, now, true);
    long accepted = acceptedAt(v.ledger(k).getLong("acceptedAt" + k, 0), pending, eligible || manual, now);
    boolean autoWanted = shouldAutoTranscribe(autoReady || autoSince > 0, skipAuto, manual, accepted > 0);
    if (autoWanted && !v.ledger(k).edit().putBoolean("hold" + k, true)
        .putLong("acceptedAt" + k, accepted).commit()) throw new IOException();
    if (id == null) {
      if (reserved.isEmpty()) {
        reserved = drive.reserve();
        if (reserved.isEmpty() || !p.edit().putString(batch, reserved).putLong("reservedAt_" + batch, now).commit())
          throw new IOException("id");
      }
      final String target = reserved;
      // v1.2.0: 백업된 뒤 대화록이 만들어지기 전까지 통화 목록 맨 위에 진행 중으로 보여 준다.
      if (autoWanted) PendingTranscribe.mark(v, k, name);
      SharedPreferences secrets = v.secure();
      boolean complete;
      try {
        complete = transfer.send(
              f,
              size,
              target,
              new Transfer.State() {
                public String saved() {
                  return secrets.getString(batch, "");
                }

                public void save(String url) throws Exception {
                  if (!secrets.edit().putString(batch, url).commit())
                    throw new IOException("session");
                }

                public void beforeSend() throws Exception {
                  if (!drive.shareAllowed(root) || !drive.shareAllowed(parent)) throw new IOException("shared");
                }

                public String open() throws Exception {
                  if (!active()) throw new IOException("changed");
                  return drive.openUpload(
                      Drive.info(parent, name)
                          .put("id", target)
                          .put("appProperties", props)
                          .put("mimeType", Vault.mime(f)),
                      Vault.mime(f),
                      size);
                }

                public boolean active() {
                  return Backup.this.active()
                      && f.length() == size
                      && f.lastModified() == time
                      && v.allowed(f);
                }

                public void progress(long n) {
                  String s =
                      name + "  ·  " + (int) (100.0 * n / size) + "%  (" + n + " / " + size + " B)";
                  Backup.this.progress(checked + " / " + total + " · " + s);
                  notifyRun(n == size ? "업로드 검증 중" : "현재 파일 " + (int) (100.0 * n / size) + "%");
                  v.ledger(k).edit().putString("partial" + k, s).apply();
                }

                public String responseId(String json) throws Exception {
                  return new JSONObject(json).getString("id");
                }
              });
      } catch (IOException failure) {
        if (replaceReservation(failure.getMessage(), 0)) quarantine(batch);
        throw failure;
      }
      if (!complete) {
        v.log("이어서 전송 예정 · " + name);
        return;
      }
      id = target;
      fresh = true;
    }
    if (!id.equals(previous) || !hash.equals(oldHash) || since <= 0)
      since = System.currentTimeMillis();
    Archive.Proof proof = new Archive.Proof(id, name, parent, size, time, hash, since);
    Archive.Remote verifiedRemote = drive.fetch(id);
    if (!proof.valid(verifiedRemote) && id.equals(reserved)) quarantine(batch);
    if (!proof.valid(verifiedRemote)
        || !same(f, size, time)
        || !hash.equals(Archive.hash(f, this::active))
        || !same(f, size, time)) throw new IOException("proof");
    if (!id.equals(previous) || !hash.equals(oldHash)) since = System.currentTimeMillis();
    SharedPreferences.Editor verifiedState = v.ledger(k).edit();
    if (autoWanted) verifiedState.putString("autoPending" + k, id);
    if (!verifiedState.putLong("ok" + k, since)
        .putString("id" + k, id)
        .putString("digest" + k, hash)
        .putLong("audit" + k, System.currentTimeMillis() + DAY)
        .remove("partial" + k)
        .commit()) throw new IOException();
    if (!reserved.isEmpty()) {
      p.edit().remove(batch).remove("reservedAt_" + batch).apply();
      v.secure().edit().remove(batch).commit();
    }
    if (!indexed.contains(verifiedRemote)) indexed.add(verifiedRemote);
    if (id.equals(reserved) && !id.equals(previous)) fresh = true;
    if (fresh) {
      uploaded++;
      v.count("up");
    }
    if (autoWanted) {
      PendingTranscribe.mark(v, k, name);
      if (!canRunRequested(autoReady, manual, aiStopped)) return;
      if (!same(f, size, time)) throw new IOException("changed");
      try {
        if (!DriveTranscripts.claim(drive.owner, id)) return;
        try {
          autoTranscribe(f, parent, id, props, hash, k, auto, manual);
        } finally { DriveTranscripts.release(drive.owner, id); }
      } catch (Exception e) {
        v.log(EngineSettings.name(auto) + " 대화 정리 보류 · " + Vault.error(e));
        throw e;
      }
    }
    if (!manual && due(f, since, k)) {
      if (!active() || !same(f, size, time)) throw new IOException("changed");
      final long verified = since;
      Archive.Proof receipt = new Archive.Proof(id, name, parent, size, time, hash, verified);
      if (!v.voice(f)
          || !Archive.remove(
              f,
              receipt,
              policy(f),
              days(f),
              System.currentTimeMillis(),
              drive::fetch,
              () ->
                  active()
                      && v.allowed(f)
                      && due(f, verified, k)
                      && f.canWrite()
                      && (android.os.Build.VERSION.SDK_INT < 30
                          || android.os.Environment.isExternalStorageManager())))
        throw new IOException("delete");
      deleted++;
      v.count("del");
      v.ledger(k)
          .edit()
          .remove("ok" + k)
          .remove("id" + k)
          .remove("digest" + k)
          .remove("audit" + k)
          .remove("attempt" + k)
          .apply();
    }
  }

  // v1.2.2: 자동 전사가 AI 한도(429)·인증 오류(401/403)를 만나면 남은 통화를 줄줄이 다시 부르지
  // 않는다. 429 는 그날까지만, 401/403 은 키를 새로 저장하거나 엔진을 다시 켤 때까지 멈춘다.
  static final String PREF_AI_STOP = "autoAiStop", PREF_AI_STOP_DAY = "autoAiStopDay";

  static String aiStop(SharedPreferences p, String today) {
    if (p == null) return SummaryBackfillPolicy.STOP_NONE;
    return SummaryBackfillPolicy.normalizeStop(
        p.getString(PREF_AI_STOP, ""), p.getString(PREF_AI_STOP_DAY, ""), today);
  }

  static void recordAiStop(SharedPreferences p, String kind) {
    if (p == null || kind == null || kind.isEmpty()) return;
    p.edit()
        .putString(PREF_AI_STOP, kind)
        .putString(PREF_AI_STOP_DAY, Vault.today())
        .apply();
  }

  // 오류 체인에서 429·401/403 을 찾아 중단 종류를 돌려준다. 없으면 "".
  static String aiStopKind(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      String k = SummaryBackfillPolicy.stopOnError(String.valueOf(t.getMessage()));
      if (!k.isEmpty()) return k;
    }
    return SummaryBackfillPolicy.STOP_NONE;
  }

  // 인증 오류 중단은 키를 새로 저장하거나 엔진을 다시 켜거나 값을 바꿀 때 풀린다.
  static void clearAuthStop(Vault v) {
    if (v == null || v.p == null) return;
    if (!SummaryBackfillPolicy.STOP_401.equals(v.p.getString(PREF_AI_STOP, ""))) return;
    v.p.edit().remove(PREF_AI_STOP).remove(PREF_AI_STOP_DAY).apply();
  }

  // v1.2.2: 시도 횟수를 되돌릴 오류인지. 잘못된 요청·키 오류 같은 4xx 거절만 되돌리고,
  // 한도(429)·서버 오류(5xx)는 시도로 센다. 되돌리면 attempts>=3 상한과 인라인 재시도가 서로
  // 물려 429/401/5xx 에서 호출이 무한 반복되기 때문. 순수 함수(단위 테스트 대상).
  static boolean rollbackAttempt(String message) {
    String m = message == null ? "" : message;
    if (m.matches("HTTP 429") || m.matches("Gemini 429")) return false;
    return m.matches("HTTP 4[0-9]{2}") || m.matches("Gemini 4[0-9]{2}");
  }

  // 엔진별 자동 전사 시도 횟수 키(v1.2.0). 엔진이 여러 개면 한 엔진의 시도 한도가
  // 다음 순위 엔진의 첫 시도를 막지 않도록 엔진마다 따로 센다.
  static String attemptsKey(String engine, String k) {
    return "gemAttempts_" + (engine == null ? "" : engine) + k;
  }

  static SharedPreferences.Editor clearAttempts(SharedPreferences.Editor e, String k) {
    e.remove("gemAttempts" + k).remove("attemptLimit" + k);
    for (String en : EngineSettings.ENGINES) e.remove(attemptsKey(en, k));
    return e;
  }

  // 보류를 풀고 왜 풀었는지 사유를 남긴다(엔진 꺼짐·키 문제·결과 형식 오류 등).
  void releaseHold(String k, String note) {
    PendingTranscribe.clear(v, k);
    SharedPreferences.Editor e =
        v.ledger(k)
            .edit()
            .remove("acceptedAt" + k)
            .remove("hold" + k)
            .remove("gemPending" + k)
            .remove("autoPending" + k)
            .remove("txtId" + k);
    clearAttempts(e, k);
    if (note != null && !note.isEmpty()) e.putString("holdNote" + k, note);
    e.commit();
  }

  // 3초 미만·환각 의심으로 건너뛴 파일을 표시해 releaseHold 뒤에도 자동 전사 대상에서 영구 제외한다.
  // 파일 내용·수정시각이 바뀌면 key 가 달라져 새 파일은 평소처럼 자동 전사된다.
  void skipAutoForever(String k, String note, String logMessage) {
    v.ledger(k).edit().putBoolean("skipAuto" + k, true).commit();
    releaseHold(k, note);
    if (logMessage != null && !logMessage.isEmpty()) v.log(logMessage);
  }

  // geminiDeleteQueue 의 읽기-수정-쓰기는 Backup·BacklogWorker 가 같은 락으로 한 번에 하나씩만 한다.
  static final Object GEMINI_DELETE_LOCK = new Object();

  void rememberGeminiDeletes(List<String> names) {
    if (names == null || names.isEmpty()) return;
    synchronized (GEMINI_DELETE_LOCK) {
      Set<String> queue = new HashSet<>(p.getStringSet("geminiDeleteQueue", new HashSet<>()));
      queue.addAll(names);
      p.edit().putStringSet("geminiDeleteQueue", queue).apply();
    }
  }

  void retryGeminiDeletes(String secret) {
    synchronized (GEMINI_DELETE_LOCK) {
      Set<String> queue = new HashSet<>(p.getStringSet("geminiDeleteQueue", new HashSet<>()));
      if (queue.isEmpty()) return;
      for (String name : new ArrayList<>(queue)) {
        if (Gemini.retryDelete(v, name, secret)) queue.remove(name);
      }
      p.edit().putStringSet("geminiDeleteQueue", queue).apply();
    }
  }

  // skipAuto 표시가 붙은 파일은 자동 전사 대상을 영구히 벗어난다(순수 판정 — 단위 테스트 대상).
  static boolean shouldAutoTranscribe(
      boolean autoReady, boolean skipAuto, boolean manual, boolean eligible) {
    return autoReady && !skipAuto && (manual || eligible);
  }

  // Routes a new call to the engine chosen by the user's priority list (1순위 → 2순위 → …).
  // v1.2.0: 1순위가 용량 초과(HTTP 413 등)·전사 실패(incomplete 등)로 막히면 켜져 있고 키가 있는
  // 다음 순위 엔진으로 자동 전환한다. 모든 엔진이 실패했을 때만 마지막 오류를 올린다.
  void autoTranscribe(
      File f, String parent, String id, JSONObject props, String hash, String k, String engine, boolean explicit)
      throws Exception {
    // 안전 가드: 실제 재생 길이가 3초 미만이면 AI 호출 없이 자동 전사만 건너뛴다(백업은 유지).
    long durationMs = Recordings.durationOf(f);
    if (FullRetranscribe.skipAutoForDuration(!explicit, durationMs)) {
      skipAutoForever(
          k, "3초 미만 건너뜀", EngineSettings.name(engine) + " 대화 정리 건너뜀 · 3초 미만");
      return;
    }
    List<String> engines =
        EngineSettings.fallbackOrder(
            AiKeys.priority(v.p), AiKeys.enabledSet(v.p), AiKeys.available(v), engine, false);
    if (engines.isEmpty()) engines = Collections.singletonList(engine);
    Exception last = null;
    for (int i = 0; i < engines.size(); i++) {
      String current = engines.get(i);
      if (current == null || current.isEmpty() || !AiKeys.ready(v, current)) continue;
      PendingTranscribe.mark(v, k, f.getName());
      try {
        if (EngineSettings.GEMINI.equals(current)) gemini(f, parent, id, hash, k, explicit);
        else transcribeEngine(f, parent, id, props, hash, k, current, explicit);
        return;
      } catch (Exception e) {
        last = e;
        String next = nextReadyEngine(engines, i);
        if (next.isEmpty() || !maySwitch(e, v.secure().contains("draft" + k))) {
          if (e instanceof ProviderFailure
              && exhausted(v.ledger(k).getInt(attemptsKey(current, k), 0), v.secure().contains("draft" + k)))
            halt(k);
          noteAiStopIfAny(e);
          throw e;
        }
        v.log(
            EngineSettings.name(current)
                + " 실패 → "
                + EngineSettings.name(next)
                + " 자동 전환 · "
                + f.getName());
      }
    }
    if (last != null) {
      noteAiStopIfAny(last);
      throw last;
    }
  }

  // AI 호출(autoTranscribe 안)에서 429·401/403으로 막혔을 때만 자동 정리 중단을 기록한다.
  // Drive API 가 같은 코드를 돌려줘도 이 경로를 타지 않아 AI 엔진이 엉뚱하게 멈추지 않는다.
  void noteAiStopIfAny(Exception e) {
    String kind = providerStop(e);
    if (kind.isEmpty()) return;
    recordAiStop(p, kind);
    v.log(
        "AI 자동 정리 중단 · "
            + (SummaryBackfillPolicy.STOP_429.equals(kind) ? "429 한도" : "인증 오류 · 키 확인"));
  }

  static String nextReadyEngine(List<String> engines, int index) {
    for (int j = index + 1; j < engines.size(); j++) {
      String id = engines.get(j);
      if (id != null && !id.isEmpty()) return id;
    }
    return "";
  }

  // Groq / Deepgram / OpenAI auto transcription: same verified .txt upload shape as Gemini.
  void transcribeEngine(
      File f, String parent, String id, JSONObject props, String hash, String k, String engine, boolean explicit)
      throws Exception {
    SharedPreferences ledger = v.ledger(k), secrets = v.secure();
    if (!ledger.edit().putBoolean("hold" + k, true).putString("autoPending" + k, id).commit())
      throw new IOException();
    String name = f.getName() + ".txt", cache = "draft" + k;
    JSONObject existing = new DriveTranscripts(drive.list(parent, "")).match(f.getName(), id);
    if (existing != null) {
      String content = drive.read(existing.getString("id"));
      if (!content.trim().isEmpty()) {
        if (partialResult(k, existing.getString("id"), content)) return;
        finishEngine(ledger, secrets, k, engine);
        return;
      }
    }
    String secret = AiKeys.get(v, engine);
    if (secret.isEmpty() || !AiKeys.ready(v, engine)) {
      if (!transcriptionConfigured()) releaseHold(k, "엔진 꺼짐");
      return;
    }
    if (!active()) return;
    String text = secrets.getString(cache, "");
    long durationMs = Recordings.durationOf(f);
    if (text.isEmpty()) {
      File copy = new File(v.c.getCacheDir(), "autocall." + Vault.ext(f));
      File wav = new File(v.c.getCacheDir(), "autoeng.wav");
      try {
        Files.copy(f.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (!hash.equals(Vault.hash(copy))) throw new IOException("changed");
        File audio = copy;
        if (SpeechEngines.ext(f).matches("amr|3ga|awb|3gp")) {
          SpeechAudio.decode(copy, wav);
          audio = wav;
        }
        // 디코딩(또는 복사)한 실제 오디오에서 길이를 다시 재고, 3초 미만이면 AI 호출 전에 건너뛴다.
        durationMs = Recordings.durationOf(audio);
        if (FullRetranscribe.skipAutoForDuration(!explicit, durationMs)) {
          skipAutoForever(
              k, "3초 미만 건너뜀", EngineSettings.name(engine) + " 대화 정리 건너뜀 · 3초 미만");
          return;
        }
        if (!active() || !AiKeys.ready(v, engine)) return;
        notifyRun(EngineSettings.name(engine) + " 대화 정리 중");
        String ak = attemptsKey(engine, k);
        int attempts = ledger.getInt(ak, 0);
        if (exhausted(attempts, false)) {
          halt(k);
          throw new IOException("uncertain");
        }
        if (!ledger.edit().putInt(ak, attempts + 1).commit()) throw new IOException();
        PromptConfig promptCfg = PromptStore.get(v.c);
        String hint =
            VocabDict.hint(p.getString(VocabDict.PREF, ""), Transcript.contact(f.getName()));
        try {
          if (EngineSettings.GROQ.equals(engine)) {
            text = SpeechEngines.transcribeGroq(AiGuard.client(drive.http, v, engine, secret, false, () -> active() && v.allowed(f)), secret, audio);
          } else if (EngineSettings.DEEPGRAM.equals(engine)) {
            text = SpeechEngines.transcribeDeepgram(AiGuard.client(drive.http, v, engine, secret, false, () -> active() && v.allowed(f)), secret, audio);
          } else {
            text =
                SpeechEngines.transcribeOpenai(
                    AiGuard.client(drive.http, v, engine, secret, false, () -> active() && v.allowed(f)), secret, Vault.MODELS[p.getInt("model", 0)], audio, hint);
          }
        } catch (Exception e) {
          // 429(한도)는 시도 횟수에 포함해 3번 뒤 멈추게 하고, 나머지 4xx 거절만 횟수를 되돌린다.
          if (rollbackAttempt(String.valueOf(e.getMessage())))
            ledger.edit().putInt(ak, attempts).commit();
          throw new ProviderFailure(e);
        }
        // v1.2.0: 낯선 화자 라벨(상담원·어머니·Speaker 1 등)은 여기서 정규화한다.
        text = Continuous.normalizeSpeakers(text);
        // 타임스탬프 환각 필터: 실제 길이(+여유)보다 뒤 시각으로 찍힌 가짜 줄은 지운다.
        // 대사가 모두 지워지면 Drive .txt를 저장하지 않고 보류만 깔끔히 풀어 둔다.
        text = FullRetranscribe.filterTranscript(text, durationMs);
        if (FullRetranscribe.emptyAfterFilter(text)) {
          skipAutoForever(
              k, "환각 의심 건너뜀", EngineSettings.name(engine) + " 대화 정리 건너뜀 · 환각 의심");
          return;
        }
        if (!Continuous.formatted(text)) throw new ProviderFailure(new IOException("incomplete"));
        if (!secrets.edit().putString(cache, text).commit()) throw new IOException();
      } finally {
        copy.delete();
        wav.delete();
      }
    } else if (durationMs > 0) {
      // 이전 시도에서 캐시해 둔 전사문도 같은 필터를 거친다.
      String filtered = FullRetranscribe.filterTranscript(text, durationMs);
      if (FullRetranscribe.emptyAfterFilter(filtered)) {
        skipAutoForever(
            k, "환각 의심 건너뜀", EngineSettings.name(engine) + " 대화 정리 건너뜀 · 환각 의심");
        secrets.edit().remove(cache).apply();
        return;
      }
      if (!filtered.equals(text)) {
        text = filtered;
        secrets.edit().putString(cache, text).apply();
      }
    }
    if (!active() || !AiKeys.ready(v, engine)) return;
    String txt = ledger.getString("txtId" + k, "");
    if (txt.isEmpty()) {
      txt = drive.reserve();
      if (!ledger.edit().putString("txtId" + k, txt).commit()) throw new IOException();
    }
    byte[] bytes = text.getBytes("UTF-8");
    JSONObject outProps =
        new JSONObject().put("recorded", Long.toString(f.lastModified())).put("audioId", id);
    if (!v.allowed(f)) throw new IOException("changed");
    String result =
        uploadDraft(ledger, k, Drive.info(parent, name).put("id", txt).put("appProperties", outProps),
            RequestBody.create(MediaType.get("text/plain; charset=utf-8"), bytes));
    if (!txt.equals(result) || !text.equals(drive.read(result))) throw new IOException("proof");
    if (partialResult(k, result, text)) return;
    // 새 녹음 원패스 정리(요약·맥락 교정·이름 추천 캐시). 실패해도 저장된 전사문은 그대로 둔다.
    try {
      NewCallPipeline.afterTranscribe(v.c, v, drive, txt, f.getName(), text, f.lastModified(), () -> active() && v.allowed(f));
    } catch (Exception ignored) {
    }
    finishEngine(ledger, secrets, k, engine);
  }

  void finishEngine(SharedPreferences ledger, SharedPreferences secrets, String k, String engine)
      throws IOException {
    PendingTranscribe.clear(v, k);
    SharedPreferences.Editor e =
        ledger
            .edit()
            .remove("acceptedAt" + k)
            .remove("hold" + k)
            .remove("gemPending" + k)
            .remove("autoPending" + k)
            .remove("txtId" + k)
            .remove("holdNote" + k);
    if (!clearAttempts(e, k).commit()) throw new IOException();
    secrets.edit().remove("draft" + k).apply();
    v.log(EngineSettings.name(engine) + " 대화 정리 저장 완료");
  }

  void gemini(File f, String parent, String id, String hash, String k, boolean explicit) throws Exception {
    SharedPreferences ledger = v.ledger(k), secrets = v.secure();
    if (!ledger.edit().putBoolean("hold" + k, true).putString("gemPending" + k, id).commit())
      throw new IOException();
    String name = f.getName() + ".txt", cache = "draft" + k;
    JSONObject existing = new DriveTranscripts(drive.list(parent, "")).match(f.getName(), id);
    if (existing != null) {
      String content = drive.read(existing.getString("id"));
      if (!content.trim().isEmpty()) {
        if (partialResult(k, existing.getString("id"), content)) return;
        finishGemini(ledger, secrets, k);
        return;
      }
    }
    String secret = secrets.getString("gemini", "");
    if (secret.isEmpty() || !AiKeys.ready(v, EngineSettings.GEMINI)) {
      if (!transcriptionConfigured()) releaseHold(k, "엔진 꺼짐");
      return;
    }
    retryGeminiDeletes(secret);
    if (!active()) return;
    String text = secrets.getString(cache, "");
    long durationMs = Recordings.durationOf(f);
    if (text.isEmpty()) {
      File copy = new File(v.c.getCacheDir(), "newcall." + Vault.ext(f)),
          wav = new File(v.c.getCacheDir(), "gemini.wav");
      try {
        Files.copy(f.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (!hash.equals(Vault.hash(copy))) throw new IOException("changed");
        File audio = copy;
        if (!Vault.ext(f).matches("m4a|mp3|mpeg|aac|flac|ogg|webm|wav|aiff|opus")) {
          SpeechAudio.decode(copy, wav);
          audio = wav;
        }
        // 디코딩(또는 복사)한 실제 오디오에서 길이를 다시 재고, 3초 미만이면 AI 호출 전에 건너뛴다.
        durationMs = Recordings.durationOf(audio);
        if (FullRetranscribe.skipAutoForDuration(!explicit, durationMs)) {
          skipAutoForever(k, "3초 미만 건너뜀", "Gemini 대화 정리 건너뜀 · 3초 미만");
          return;
        }
        if (!active() || !AiKeys.ready(v, EngineSettings.GEMINI)) return;
        notifyRun("Gemini 대화 정리 중");
        String ak = attemptsKey(EngineSettings.GEMINI, k);
        int attempts = ledger.getInt(ak, 0);
        if (exhausted(attempts, false)) {
          halt(k);
          throw new IOException("uncertain");
        }
        if (!ledger.edit().putInt(ak, attempts + 1).commit()) throw new IOException();
        try {
          PromptConfig promptCfg = PromptStore.get(v.c);
          String hint =
              VocabDict.hint(p.getString(VocabDict.PREF, ""), Transcript.contact(f.getName()));
          Gemini gem = new Gemini(AiGuard.client(drive.http, v, EngineSettings.GEMINI, secret, false, () -> active() && v.allowed(f)), secret, promptCfg, hint);
          try {
            text = gem.transcribe(audio);
          } finally {
            rememberGeminiDeletes(gem.failedDeletes);
          }
        } catch (Exception e) {
          // 429·5xx 는 시도 횟수에 포함하고(429 롤백 제거), 나머지 4xx 거절만 횟수를 되돌린다.
          if (rollbackAttempt(String.valueOf(e.getMessage())))
            ledger.edit().putInt(ak, attempts).commit();
          throw new ProviderFailure(e);
        }
        text = Continuous.normalizeSpeakers(text);
        // 타임스탬프 환각 필터: 실제 길이(+여유)보다 뒤 시각으로 찍힌 가짜 줄은 지운다.
        text = FullRetranscribe.filterTranscript(text, durationMs);
        if (FullRetranscribe.emptyAfterFilter(text)) {
          skipAutoForever(k, "환각 의심 건너뜀", "Gemini 대화 정리 건너뜀 · 환각 의심");
          return;
        }
        if (!Continuous.formatted(text)) throw new ProviderFailure(new IOException("incomplete"));
        if (!secrets.edit().putString(cache, text).commit()) throw new IOException();
      } finally {
        copy.delete();
        wav.delete();
      }
    } else if (durationMs > 0) {
      // 이전 시도에서 캐시해 둔 전사문도 같은 필터를 거친다.
      String filtered = FullRetranscribe.filterTranscript(text, durationMs);
      if (FullRetranscribe.emptyAfterFilter(filtered)) {
        skipAutoForever(k, "환각 의심 건너뜀", "Gemini 대화 정리 건너뜀 · 환각 의심");
        secrets.edit().remove(cache).apply();
        return;
      }
      if (!filtered.equals(text)) {
        text = filtered;
        secrets.edit().putString(cache, text).apply();
      }
    }
    if (!active() || !AiKeys.ready(v, EngineSettings.GEMINI)) return;
    String txt = ledger.getString("txtId" + k, "");
    if (txt.isEmpty()) {
      txt = drive.reserve();
      if (!ledger.edit().putString("txtId" + k, txt).commit()) throw new IOException();
    }
    byte[] bytes = text.getBytes("UTF-8");
    JSONObject props =
        new JSONObject().put("recorded", Long.toString(f.lastModified())).put("audioId", id);
    if (!v.allowed(f)) throw new IOException("changed");
    String result =
        uploadDraft(ledger, k, Drive.info(parent, name).put("id", txt).put("appProperties", props),
            RequestBody.create(MediaType.get("text/plain; charset=utf-8"), bytes));
    if (!txt.equals(result) || !text.equals(drive.read(result))) throw new IOException("proof");
    if (partialResult(k, result, text)) return;
    // 새 녹음 원패스 정리(요약·맥락 교정·이름 추천 캐시). 실패해도 저장된 전사문은 그대로 둔다.
    try {
      NewCallPipeline.afterTranscribe(v.c, v, drive, txt, f.getName(), text, f.lastModified(), () -> active() && v.allowed(f));
    } catch (Exception ignored) {
    }
    finishGemini(ledger, secrets, k);
  }

  void finishGemini(SharedPreferences ledger, SharedPreferences secrets, String k)
      throws IOException {
    PendingTranscribe.clear(v, k);
    SharedPreferences.Editor e =
        ledger
            .edit()
            .remove("acceptedAt" + k)
            .remove("hold" + k)
            .remove("gemPending" + k)
            .remove("autoPending" + k)
            .remove("txtId" + k)
            .remove("holdNote" + k);
    if (!clearAttempts(e, k).commit()) throw new IOException();
    secrets.edit().remove("draft" + k).apply();
    v.log("Gemini 대화 정리 저장 완료");
  }

  void transcript(
      File f, String parent, String id, JSONObject props, String hash, String key, boolean manual)
      throws Exception {
    if (!v.ledger(key).edit().putBoolean("hold" + key, true).commit()) return;
    String name = f.getName() + ".txt";
    for (JSONObject r : drive.list(parent, "name=" + Drive.quote(name))) {
      JSONObject a = r.optJSONObject("appProperties");
      if (a != null && id.equals(a.optString("audioId")) && r.optLong("size") > 0) {
        v.ledger(key).edit().remove("hold" + key).commit();
        v.log("기존 대화 확인");
        return;
      }
    }
    if (f.length() > 25000000) {
      v.log("대화 정리 형식 또는 용량 제한 · 원본 유지");
      return;
    }
    String secret = v.secure().getString("key", "");
    if (secret.isEmpty() || !active() || p.getLong("enabled", 0) == 0) return;
    if (!manual && p.contains("sent" + hash)) {
      v.log("중복 과금 방지 · 수동 확인 필요");
      return;
    }
    File tmp = new File(v.c.getCacheDir(), "speech." + Vault.ext(f));
    File wav = new File(v.c.getCacheDir(), "converted.wav");
    try {
      Files.copy(f.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
      if (!Vault.hash(tmp).equals(hash) || !active() || p.getLong("enabled", 0) == 0) return;
      File audio = tmp;
      if (!Vault.ext(f).matches("m4a|mp3|mp4|mpga|mpeg|flac|ogg|webm|wav")) {
        SpeechAudio.decode(tmp, wav);
        audio = wav;
      }
      if (!active() || p.getLong("enabled", 0) == 0) return;
      if (!p.edit().putBoolean("sent" + hash, true).commit()) return;
      String hint =
          VocabDict.hint(p.getString(VocabDict.PREF, ""), Transcript.contact(f.getName()));
      if (!v.allowed(f)) return;
      String text =
          drive.transcribe(audio, secret, Vault.MODELS[p.getInt("model", 0)], hint);
      byte[] bytes = text.getBytes("UTF-8");
      if (!v.allowed(f)) return;
      String txt =
          drive.upload(
              Drive.info(parent, name).put("appProperties", props.put("audioId", id)),
              RequestBody.create(MediaType.get("text/plain; charset=utf-8"), bytes));
      JSONObject r = drive.meta(txt);
      if (txt.equals(r.getString("id"))
          && bytes.length == r.getLong("size")
          && !r.getBoolean("trashed")) {
        v.ledger(key).edit().remove("hold" + key).commit();
        v.log("대화 정리 저장 완료");
      }
    } finally {
      tmp.delete();
      wav.delete();
    }
  }

  static boolean canRunRequested(boolean ready, boolean manual, boolean stopped) {
    return ready && (manual || !stopped);
  }

  private long configuredSince() {
    long since = 0;
    for (String engine : EngineSettings.ENGINES) {
      long at = AiKeys.enabledSince(v, engine);
      if (AiKeys.on(p, engine) && at > 0 && (since == 0 || at < since)) since = at;
    }
    return since;
  }

  private boolean transcriptionConfigured() {
    return configuredSince() > 0 || !AiKeys.firstReady(v).isEmpty();
  }

  // 공급자 호출 내부의 오류만 엔진 변경과 AI 중단 판단에 사용한다.
  static final class ProviderFailure extends IOException {
    ProviderFailure(Exception cause) { super(cause.getMessage(), cause); }
  }

  static String providerStop(Exception error) {
    return error instanceof ProviderFailure ? aiStopKind(error) : "";
  }

  static boolean maySwitch(Exception error, boolean hasDraft) {
    return !hasDraft && error instanceof ProviderFailure
        && !"AI disabled".equals(error.getMessage())
        && EngineSettings.shouldFallback(error.getMessage());
  }

  static boolean replaceReservation(String failure, long age) {
    return "proof".equals(failure) || "HTTP 409".equals(failure)
        || "HTTP 410".equals(failure) || "HTTP 400".equals(failure)
        || ("HTTP 404".equals(failure) && age >= DAY);
  }

  private void quarantine(String batch) throws Exception {
    // 세션이 이전 식별자에 붙은 채 재사용되지 않도록 먼저 끊는다.
    if (!v.secure().edit().remove(batch).commit()
        || !p.edit().putString("stale_" + batch, p.getString(batch, ""))
            .remove(batch).remove("reservedAt_" + batch).commit()) throw new IOException("session");
    index.clear();
  }

  static long acceptedAt(long prior, boolean pending, boolean eligible, long now) {
    return prior > 0 ? prior : pending || eligible ? now : 0;
  }

  static boolean exhausted(int attempts, boolean hasDraft) {
    return attempts >= 3 && !hasDraft;
  }

  private void halt(String k) throws IOException {
    PendingTranscribe.clear(v, k);
    if (!v.ledger(k).edit().putBoolean("attemptLimit" + k, true)
        .putBoolean("hold" + k, true).putString("holdNote" + k, "시도 한도 도달 · 직접 재시도 필요")
        .commit()) throw new IOException("ledger");
  }

  private String uploadDraft(SharedPreferences ledger, String k, JSONObject info, RequestBody body)
      throws Exception {
    try {
      return drive.upload(info, body);
    } catch (IOException e) {
      if (replaceReservation(e.getMessage(), 0)) {
        ledger.edit().putString("staleTxt" + k, info.getString("id")).remove("txtId" + k).commit();
      }
      throw e;
    }
  }

  private boolean partialResult(String k, String id, String text) throws IOException {
    if (!Gemini.partial(text)) return false;
    if (!v.ledger(k).edit().putBoolean("hold" + k, true).putString("partialText" + k, id)
        .putString("holdNote" + k, "부분 전사 · 원음 보존").commit()) throw new IOException("hold");
    v.log("부분 전사만 저장됨 · 원음 보존, 다시 정리 필요");
    return true;
  }

  // 명시적으로 비용을 확인한 한 건에만 자동 건너뛰기를 우회한다.
  static boolean skipForRequest(boolean skipped, boolean explicit) { return skipped && !explicit; }
}

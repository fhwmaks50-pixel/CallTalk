package kr.hyuni.callbackup;

import android.content.Context;
import androidx.work.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// Quietly uploads locally edited transcripts (.txt) to Drive and clears each pending marker
// only after the upload is verified. Leftovers from a forced close are flushed on next launch.
public final class PendingSync extends Worker {
  static final String WORK = "pendingSync13";
  static final ReentrantLock LOCK = new ReentrantLock();

  public PendingSync(Context c, WorkerParameters p) {
    super(c, p);
  }

  static void enqueue(Context c) {
    try {
      WorkManager.getInstance(c)
          .enqueueUniqueWork(
              WORK,
              ExistingWorkPolicy.APPEND_OR_REPLACE,
              new OneTimeWorkRequest.Builder(PendingSync.class)
                  .setConstraints(
                      new Constraints.Builder()
                          .setRequiredNetworkType(NetworkType.CONNECTED)
                          .build())
                  .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                  .build());
    } catch (Exception ignored) {
    }
  }

  // 로그아웃 등으로 계정이 바뀌면 남아 있던 동기화 작업을 즉시 멈춘다.
  static void cancel(Context c) {
    try {
      WorkManager.getInstance(c).cancelUniqueWork(WORK);
    } catch (Exception ignored) {
    }
  }

  @Override
  public Result doWork() {
    Context c = getApplicationContext();
    if (!LOCK.tryLock()) return Result.retry();
    try {
      Vault v = new Vault(c);
      String owner = v.owner();
      if (owner.isEmpty()) return Result.success();
      File f = PendingQueue.file(c, owner);
      List<PendingEdits.Item> items;
      synchronized (PendingQueue.class) {
        items = PendingEdits.checked(f);
      }
      items.removeIf(item -> item.conflict);
      if (items.isEmpty()) return Result.success();
      if (!owner.equals(v.owner())) return Result.success();
      Drive d;
      try {
        d = new Drive(c);
      } catch (Exception e) {
        String m = String.valueOf(e.getMessage());
        if ("login".equals(m) || "consent".equals(m)) return Result.success();
        return Result.retry();
      }
      if (!owner.equals(d.owner) || !owner.equals(v.owner())) return Result.success();
      boolean retry = false, changed = false;
      for (PendingEdits.Item it : new ArrayList<>(items)) {
        if (isStopped()) return Result.retry();
        if (!owner.equals(new Vault(c).owner())) return Result.success();
        PendingEdits.Item current = it;
        try {
          // A previous worker may have stopped after PATCH but before writing the receipt.
          if (!it.sending.isEmpty()) {
            String remote = DriveTranscripts.readPending(d, it.id);
            synchronized (PendingQueue.class) {
              List<PendingEdits.Item> latest = PendingEdits.checked(f);
              boolean more = PendingEdits.reconcile(latest, it.id, remote);
              if (!PendingEdits.save(f, latest)) return Result.retry();
              if (!more) continue;
            }
          }
          synchronized (PendingQueue.class) {
            List<PendingEdits.Item> snapshot = PendingEdits.checked(f);
            current = PendingEdits.find(snapshot, it.id);
            if (current == null || current.conflict) continue;
            current.sending = current.text;
            if (!PendingEdits.save(f, snapshot)) return Result.retry();
          }
          DriveTranscripts.writePending(v, d, current);
          synchronized (PendingQueue.class) {
            List<PendingEdits.Item> latest = PendingEdits.checked(f);
            // replaceText verified the actual remote text, including the no-op case.
            if (PendingEdits.reconcile(latest, current.id, current.sending)) retry = true;
            if (!PendingEdits.save(f, latest)) return Result.retry();
          }
          changed = true;
        } catch (Exception e) {
          String m = String.valueOf(e.getMessage());
          boolean conflict = "conflict".equals(m) || "HTTP 412".equals(m) || "no validator".equals(m);
          synchronized (PendingQueue.class) {
            List<PendingEdits.Item> latest = PendingEdits.checked(f);
            PendingEdits.Item target = PendingEdits.find(latest, current.id);
            if (target != null) {
              target.attempts++;
              if (conflict) PendingEdits.conflict(latest, current.id);
              if (!PendingEdits.save(f, latest)) return Result.retry();
            }
          }
          if (conflict) {
            v.log("수정 저장 대기 · Drive 원문이 바뀌었어요 · 앱에서 다시 확인해 주세요");
          } else if ("login".equals(m) || "consent".equals(m)) {
            return Result.success();
          } else {
            retry = true;
          }
        }
      }
      if (changed) v.log("수정한 대화를 Drive에 저장했어요");
      return retry ? Result.retry() : Result.success();
    } catch (Exception e) {
      if ("queue unreadable".equals(e.getMessage()))
        new Vault(c).log("저장 대기열을 읽지 못해 기존 편집을 보존하고 동기화를 보류했어요");
      return Result.retry();
    } finally {
      LOCK.unlock();
    }
  }
}

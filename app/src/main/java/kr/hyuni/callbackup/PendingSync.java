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
        items = PendingEdits.load(f);
      }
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
        PendingEdits.Item current;
        synchronized (PendingQueue.class) {
          current = PendingEdits.find(PendingEdits.load(f), it.id);
        }
        if (current == null) continue;
        try {
          d.replaceText(current.id, current.base, current.text);
          synchronized (PendingQueue.class) {
            List<PendingEdits.Item> latest = PendingEdits.load(f);
            latest = PendingEdits.remove(latest, current.id, current.text);
            // 업로드 중에 더 새 편집 C가 들어왔으면 C의 기준 원문을 방금 올린 B로 옮긴다.
            latest = PendingEdits.rebase(latest, current.id, current.text);
            PendingEdits.save(f, latest);
          }
          changed = true;
        } catch (Exception e) {
          String m = String.valueOf(e.getMessage());
          boolean conflict = "conflict".equals(m) || "HTTP 412".equals(m);
          synchronized (PendingQueue.class) {
            List<PendingEdits.Item> latest = PendingEdits.load(f);
            PendingEdits.Item target = PendingEdits.find(latest, current.id);
            if (target != null) {
              target.attempts++;
              if (conflict) PendingEdits.conflict(latest, current.id);
              PendingEdits.save(f, latest);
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
      return Result.retry();
    } finally {
      LOCK.unlock();
    }
  }
}

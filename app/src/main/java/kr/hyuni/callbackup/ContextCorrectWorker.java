package kr.hyuni.callbackup;

import android.content.Context;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

// Periodic worker that gently corrects one cached transcript per run when the user opted in.
public final class ContextCorrectWorker extends Worker {
  public ContextCorrectWorker(Context c, WorkerParameters p) {
    super(c, p);
  }

  @Override
  public Result doWork() {
    try {
      ContextCorrector.run(getApplicationContext(), 1);
    } catch (Exception ignored) {
    }
    return Result.success();
  }
}

package kr.hyuni.callbackup;

// Pure rules for retrying transient backup failures inline and keeping the queue moving.
final class BackupRetry {
  // Short waits before the 1st, 2nd and 3rd inline retry of the same file (2s -> 5s -> 10s).
  static final long[] DELAYS_MS = {2000L, 5000L, 10000L};
  // A file that still fails is skipped for this cooldown and the run continues with the next file.
  static final long COOLDOWN_MS = 3 * 60 * 1000L;
  // Only a streak of this many different files failing for network reasons stops the whole queue.
  static final int MAX_CONSECUTIVE_FAILURES = 5;

  static int retries() {
    return DELAYS_MS.length;
  }

  static long delayMs(int retry) {
    return DELAYS_MS[Math.max(0, Math.min(retry, DELAYS_MS.length - 1))];
  }

  static long cooldownUntil(long now) {
    return now + COOLDOWN_MS;
  }

  static String cooldownMessage() {
    return (COOLDOWN_MS / 60000L) + "분 뒤 자동 재시도";
  }

  static boolean abortQueue(int consecutiveFailures) {
    return consecutiveFailures >= MAX_CONSECUTIVE_FAILURES;
  }

  // Counts consecutive files that ended in a transient failure; a success or a non-transient
  // failure resets the streak.
  static final class Tracker {
    int consecutive;

    boolean record(boolean transientFailure) {
      if (!transientFailure) {
        consecutive = 0;
        return false;
      }
      consecutive++;
      return abortQueue(consecutive);
    }

    void reset() {
      consecutive = 0;
    }

    int streak() {
      return consecutive;
    }
  }
}

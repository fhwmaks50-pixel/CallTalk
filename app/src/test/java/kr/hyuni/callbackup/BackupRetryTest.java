package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import org.junit.Test;

public class BackupRetryTest {
  @Test
  public void inlineRetryDelaysAreShortAndIncreasing() {
    assertEquals(3, BackupRetry.retries());
    assertEquals(2000L, BackupRetry.delayMs(0));
    assertEquals(5000L, BackupRetry.delayMs(1));
    assertEquals(10000L, BackupRetry.delayMs(2));
    long previous = 0;
    for (int i = 0; i < BackupRetry.retries(); i++) {
      long wait = BackupRetry.delayMs(i);
      assertTrue(wait > previous);
      assertTrue(wait <= 15000L);
      previous = wait;
    }
    // Out-of-range indexes clamp to the schedule instead of throwing.
    assertEquals(BackupRetry.delayMs(0), BackupRetry.delayMs(-1));
    assertEquals(BackupRetry.delayMs(BackupRetry.retries() - 1), BackupRetry.delayMs(99));
  }

  @Test
  public void failedFileGetsShortCooldown() {
    long now = 1_700_000_000_000L;
    long until = BackupRetry.cooldownUntil(now);
    assertTrue(BackupRetry.COOLDOWN_MS >= 2 * 60_000L);
    assertTrue(BackupRetry.COOLDOWN_MS <= 5 * 60_000L);
    assertEquals(BackupRetry.COOLDOWN_MS, until - now);
    assertTrue(BackupRetry.cooldownMessage().contains("분"));
  }

  @Test
  public void queueAbortsOnlyAfterConsecutiveFileFailures() {
    assertFalse(BackupRetry.abortQueue(0));
    assertFalse(BackupRetry.abortQueue(4));
    assertTrue(BackupRetry.abortQueue(5));
    assertTrue(BackupRetry.abortQueue(6));
    assertEquals(5, BackupRetry.MAX_CONSECUTIVE_FAILURES);
  }

  @Test
  public void trackerCountsStreakAndResets() {
    BackupRetry.Tracker tracker = new BackupRetry.Tracker();
    for (int i = 1; i <= 4; i++) {
      assertFalse(tracker.record(true));
      assertEquals(i, tracker.streak());
    }
    // Fifth distinct file failing in a row stops the queue.
    assertTrue(tracker.record(true));
    assertEquals(5, tracker.streak());

    // A success or a non-transient failure resets the streak.
    tracker.reset();
    assertFalse(tracker.record(true));
    assertFalse(tracker.record(false));
    assertEquals(0, tracker.streak());
    assertFalse(tracker.record(true));
    assertFalse(tracker.record(true));
    assertFalse(tracker.record(true));
    assertFalse(tracker.record(true));
    assertTrue(tracker.record(true));
  }

  @Test
  public void authErrorsAreDetectedThroughCauseChain() {
    assertTrue(Continuous.authRequired(new IOException("login")));
    assertTrue(Continuous.authRequired(new IOException("consent")));
    assertTrue(Continuous.authRequired(new IOException("HTTP 401", new IOException("login"))));
    assertTrue(Continuous.authRequired(new RuntimeException(new IOException("consent"))));
    assertFalse(Continuous.authRequired(new IOException("HTTP 401")));
    assertFalse(Continuous.authRequired(new IOException("HTTP 503")));
    assertFalse(Continuous.authRequired(new IOException(new SocketException("reset"))));
    assertFalse(Continuous.authRequired(null));
  }

  @Test
  public void transientErrorsAreRetriedAndAuthErrorsAreNotTransient() {
    assertTrue(Continuous.transientError(new IOException(new SocketException("broken pipe"))));
    assertTrue(Continuous.transientError(new SocketTimeoutException("timeout")));
    assertTrue(Continuous.transientError(new IOException("HTTP 429")));
    assertTrue(Continuous.transientError(new IOException("HTTP 503")));
    assertFalse(Continuous.transientError(new IOException("proof")));
    assertFalse(Continuous.transientError(new IOException("login")));
    assertFalse(Continuous.transientError(new IOException("consent")));
    assertFalse(Continuous.transientError(new IOException("changed")));
  }
}

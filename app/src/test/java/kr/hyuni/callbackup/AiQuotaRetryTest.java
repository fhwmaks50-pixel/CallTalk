package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.IOException;
import org.junit.Test;

// v1.2.2: 429·401/403 롤백 + 인라인 재시도가 물려 무한 과금 루프가 되던 경로를 막는 규칙.
public class AiQuotaRetryTest {
  @Test
  public void rollbackOnlyForRejectedRequestsNotQuotaOrServerErrors() {
    assertTrue(Backup.rollbackAttempt("HTTP 400"));
    assertTrue(Backup.rollbackAttempt("HTTP 401"));
    assertTrue(Backup.rollbackAttempt("HTTP 403"));
    assertTrue(Backup.rollbackAttempt("HTTP 404"));
    assertTrue(Backup.rollbackAttempt("Gemini 400"));
    assertTrue(Backup.rollbackAttempt("Gemini 401"));
    assertTrue(Backup.rollbackAttempt("Gemini 403"));

    assertFalse(Backup.rollbackAttempt("HTTP 429"));
    assertFalse(Backup.rollbackAttempt("HTTP 500"));
    assertFalse(Backup.rollbackAttempt("HTTP 503"));
    assertFalse(Backup.rollbackAttempt("Gemini 429"));
    assertFalse(Backup.rollbackAttempt("Gemini 500"));
    assertFalse(Backup.rollbackAttempt("Gemini 503"));
    assertFalse(Backup.rollbackAttempt("incomplete"));
    assertFalse(Backup.rollbackAttempt(null));
  }

  @Test
  public void stopKindFindsQuotaAndAuthErrorsInCauseChain() {
    assertEquals(SummaryBackfillPolicy.STOP_429, Backup.aiStopKind(new IOException("HTTP 429")));
    assertEquals(SummaryBackfillPolicy.STOP_429, Backup.aiStopKind(new IOException("Gemini 429")));
    assertEquals(SummaryBackfillPolicy.STOP_401, Backup.aiStopKind(new IOException("HTTP 401")));
    assertEquals(SummaryBackfillPolicy.STOP_401, Backup.aiStopKind(new IOException("Gemini 403")));
    assertEquals(
        SummaryBackfillPolicy.STOP_429,
        Backup.aiStopKind(new RuntimeException(new IOException("Groq 429"))));
    assertEquals(
        SummaryBackfillPolicy.STOP_NONE, Backup.aiStopKind(new IOException("Gemini 503")));
    assertEquals(SummaryBackfillPolicy.STOP_NONE, Backup.aiStopKind(new IOException("incomplete")));
    assertEquals(SummaryBackfillPolicy.STOP_NONE, Backup.aiStopKind(null));
  }

  @Test
  public void dayStopFor429ClearsNextDayBut401StaysUntilKeySaved() {
    assertEquals(
        SummaryBackfillPolicy.STOP_429,
        SummaryBackfillPolicy.normalizeStop(
            SummaryBackfillPolicy.STOP_429, "2026-12-25", "2026-12-25"));
    assertEquals(
        SummaryBackfillPolicy.STOP_NONE,
        SummaryBackfillPolicy.normalizeStop(
            SummaryBackfillPolicy.STOP_429, "2026-12-25", "2026-12-26"));
    assertEquals(
        SummaryBackfillPolicy.STOP_401,
        SummaryBackfillPolicy.normalizeStop(
            SummaryBackfillPolicy.STOP_401, "2026-12-25", "2026-12-26"));
  }
}

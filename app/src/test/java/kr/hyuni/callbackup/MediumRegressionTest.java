package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.json.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MediumRegressionTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test public void m01DriveQuotaDoesNotStopProvider() throws Exception {
    IOException drive = new IOException("HTTP 429");
    assertEquals("", Backup.providerStop(drive));
    assertEquals(SummaryBackfillPolicy.STOP_429, Backup.providerStop(new Backup.ProviderFailure(drive)));
  }

  @Test public void m02UploadFailuresKeepDraft() throws Exception {
    IOException error = new IOException("HTTP 503");
    assertFalse(Backup.maySwitch(error, false));
    assertFalse(Backup.maySwitch(new Backup.ProviderFailure(error), true));
    assertTrue(Backup.maySwitch(new Backup.ProviderFailure(error), false));
  }

  @Test public void m03ReplaceOnlyInvalidOrExpiredReservations() throws Exception {
    assertFalse(Backup.replaceReservation("HTTP 404", 1));
    assertFalse(Backup.replaceReservation("HTTP 503", Backup.DAY));
    assertTrue(Backup.replaceReservation("HTTP 404", Backup.DAY));
    assertTrue(Backup.replaceReservation("proof", 0));
  }

  @Test public void m04PendingSurvivesEngineChange() throws Exception {
    assertEquals(10, Backup.acceptedAt(10, true, false, 20));
    assertEquals(20, Backup.acceptedAt(0, true, false, 20));
    assertEquals(0, Backup.acceptedAt(0, false, false, 20));
  }

  @Test public void m05ExhaustedJobsDoNotRestartOnAudit() throws Exception {
    assertTrue(Backup.exhausted(3, false));
    assertFalse(Backup.exhausted(3, true));
    assertFalse(Backup.exhausted(0, false));
  }
}

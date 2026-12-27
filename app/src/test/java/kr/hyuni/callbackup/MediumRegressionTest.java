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

  @Test public void m21OneFieldJob() throws Exception {
    assertTrue(FullRetranscribe.RUNNING.add("unit"));
    try { assertFalse(FullRetranscribe.RUNNING.add("unit")); }
    finally { FullRetranscribe.RUNNING.remove("unit"); }
  }

  @Test public void m22RetryBudget() throws Exception {
    assertTrue(FullRetranscribe.retryable(0));
    assertTrue(FullRetranscribe.retryable(1));
    assertFalse(FullRetranscribe.retryable(2));
  }

  @Test public void m23MissingAudio() throws Exception {
    SortedSet<Long> gaps = new TreeSet<>();
    gaps.add(61000L);
    assertTrue(LiveTranscriber.withGaps(Collections.emptyList(), gaps).contains("01:01"));
    assertEquals("", LiveTranscriber.withGaps(Collections.emptyList(), new TreeSet<>()));
  }

  @Test public void m24WindowPreservesDraft() throws Exception {
    List<LiveTranscriber.Line> all = new ArrayList<>();
    for (int i = 0; i <= 1000; i++) all.add(new LiveTranscriber.Line(i*1000, "A", "unit" + i));
    assertEquals(1000, LiveTranscriber.window(all).size());
    assertSame(all.get(1), LiveTranscriber.window(all).get(0));
    assertTrue(LiveTranscriber.buildDraft(all).contains("unit0"));
  }

  @Test public void m25PartialHold() throws Exception {
    String raw = "요약: unit\n" + Transcript.SEPARATOR_LINE + "\n[00:01] A: unit";
    assertTrue(Gemini.partial(FullRetranscribe.filterTranscript(Gemini.markPartial(raw), 5000)));
    assertFalse(Gemini.partial(raw));
  }

  @Test public void m26DeleteStatus() throws Exception {
    assertFalse(Gemini.deletionConfirmed(403));
    assertFalse(Gemini.deletionConfirmed(503));
    assertTrue(Gemini.deletionConfirmed(404));
    assertTrue(Gemini.deletionConfirmed(204));
  }

  @Test public void m27RequestFormat() throws Exception {
    assertTrue(SpeechEngines.supportsVerbose("whisper-1"));
    assertFalse(SpeechEngines.supportsVerbose("gpt-4o-mini-transcribe"));
    assertFalse(SpeechEngines.supportsVerbose(null));
  }

  @Test public void m28SplitAndJoin() throws Exception {
    File wave = tmp.newFile();
    try (FileOutputStream out = new FileOutputStream(wave)) {
      out.write(LiveTranscriber.wavHeader(64004, 16000, 2, 16));
      out.write(new byte[64004]);
    }
    List<File> seen = new ArrayList<>();
    String result = SpeechAudio.splitWave(wave, 64045, part -> {
      seen.add(part);
      assertEquals(0, (part.length()-44)%4);
      return "[00:00] 상대: unit";
    });
    assertEquals(2, seen.size());
    assertTrue(result.contains("[00:01]"));
    for (File part : seen) assertFalse(part.exists());
    assertThrows(IOException.class, () -> SpeechAudio.splitWave(wave, 64045, part -> ""));
  }
}

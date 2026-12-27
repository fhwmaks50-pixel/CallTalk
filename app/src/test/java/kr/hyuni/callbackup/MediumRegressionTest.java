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

  private static String source(String name) throws Exception {
    File main = new File("src/main");
    if (!main.isDirectory()) main = new File("app/src/main");
    return new String(Files.readAllBytes(new File(main, "java/kr/hyuni/callbackup/" + name + ".java").toPath()), StandardCharsets.UTF_8);
  }

  @Test public void m35RelocateAfterConfirmation() throws Exception {
    BubbleEdit old = new BubbleEdit(new Transcript("[00:00] 나: unit\n[00:03] 상대: two"), 1);
    assertEquals(-1, BubbleEdit.locate(new Transcript(""), old));
    assertEquals(0, BubbleEdit.locate(new Transcript("[00:03] 상대: two"), old));
  }

  @Test public void m36NoWritePermissionLoop() throws Exception {
    String src = source("InboxActivity");
    String branch = src.substring(src.indexOf("if (code == REQ_WRITE)"), src.indexOf("if (code != REQ_AUDIO)"));
    assertTrue(branch.contains("onAllFilesReturn()"));
    assertFalse(branch.contains("startRecordingFlow()"));
  }

  @Test public void m37WriteSeparateFromRead() throws Exception {
    assertTrue(FolderAccess.needsWrite(29, false));
    assertFalse(FolderAccess.needsWrite(29, true));
    assertFalse(FolderAccess.needsWrite(30, false));
  }

  @Test public void m38RequireRecordingFolder() throws Exception {
    assertFalse(FolderAccess.readable(Arrays.asList(tmp.newFile().getPath())));
    assertTrue(FolderAccess.readable(Arrays.asList(tmp.newFolder().getPath())));
  }

  @Test public void m39OfflineRoom() throws Exception {
    String room = source("RoomActivity");
    int pending = room.indexOf("PendingEdits.Item pend =");
    int lookup = room.indexOf("cachedTranscript()", pending);
    int connect = room.indexOf("d = new Drive(this)", pending);
    assertTrue(pending > 0 && lookup > pending && connect > lookup);
    assertTrue(room.contains("if (cached == null)"));
  }

  @Test public void m40WifiPolicy() throws Exception {
    assertFalse(FastLoadPolicy.allowNetwork(true, true, false));
    assertTrue(FastLoadPolicy.allowNetwork(true, false, false));
    assertFalse(FastLoadPolicy.allowNetwork(false, false, true));
  }

  @Test public void m41SaveFailureIncomplete() throws Exception {
    assertFalse(FastLoadPolicy.complete(9, 10, true));
    assertFalse(FastLoadPolicy.complete(9, 10, false));
    assertTrue(FastLoadPolicy.complete(10, 10, false));
  }

  @Test public void m42AuthNotPermanentSkip() throws Exception {
    assertTrue(FastLoadPolicy.authError("HTTP 401"));
    assertTrue(FastLoadPolicy.authError("login"));
    assertTrue(FastLoadPolicy.authError("HTTP 403"));
    assertFalse(FastLoadPolicy.authError("HTTP 404"));
  }

  @Test public void m43ApplyBacklogConstraints() throws Exception {
    assertTrue(source("MainActivity").contains("Backlog.reschedule(v)"));
    assertTrue(source("Backlog").contains("schedule(v.c, v, ExistingWorkPolicy.REPLACE)"));
  }

  @Test public void m44SaveBeforePublishing() throws Exception {
    String room = source("RoomActivity");
    int begin = room.indexOf("private void applyLocal(");
    int queue = room.indexOf("edits.execute(", begin);
    int disk = room.indexOf("LocalStore.saveIfUnchanged(", begin);
    int publish = room.indexOf("onSaved.run()", begin);
    assertTrue(begin > 0 && begin < queue && queue < disk && disk < publish);
    assertTrue(room.contains("edits.shutdown()"));
  }

  @Test public void m45ContactsOffMain() throws Exception {
    String aliases = source("AliasStore");
    int guard = aliases.indexOf("android.os.Looper.myLooper()");
    assertTrue(guard >= 0 && guard < aliases.indexOf(".query("));
    assertFalse(AliasStore.confirmedUnsaved((Set<String>) null, "unit"));
  }

  @Test public void m46WaitForFinalize() throws Exception {
    assertFalse(RecordingActivity.saveFinished(false, true));
    assertFalse(RecordingActivity.saveFinished(true, false));
    assertTrue(RecordingActivity.saveFinished(false, false));
  }
}

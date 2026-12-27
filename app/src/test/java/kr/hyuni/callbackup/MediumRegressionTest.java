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

  @Test public void m47AccountSuggestions() throws Exception {
    assertNotEquals(AliasStore.aiStoreName("a"), AliasStore.aiStoreName("b"));
    assertNotEquals(AliasStore.aiStoreName(""), ContactAliases.PREF_ALIASES);
    assertEquals(AliasStore.aiStoreName(" A "), AliasStore.aiStoreName("a"));
  }

  @Test public void m48KeepCorrectionOwner() throws Exception {
    String src = source("ContextCorrector");
    assertTrue(src.contains("if (!owner.equals(v.owner()) || !PendingQueue.mark(c, owner,"));
    assertTrue(src.contains("PendingQueue.flush(c, owner)"));
    assertFalse(src.contains("PendingQueue.mark(c, v.owner()"));
  }

  @Test public void m49UniqueShareFiles() throws Exception {
    File dir = tmp.newFolder();
    File first = RecordingShare.newImage(dir, "unit", 1);
    Files.write(first.toPath(), new byte[]{1});
    assertNotEquals(first, RecordingShare.newImage(dir, "unit", 1));
    assertEquals(1, first.length());
  }

  @Test public void m50NeverSharePartialImages() throws Exception {
    assertFalse(RecordingShare.completeImages(11, 11, false));
    assertFalse(RecordingShare.completeImages(2, 2, true));
    assertFalse(RecordingShare.completeImages(0, 1, true));
    assertTrue(RecordingShare.completeImages(10, 11, true));
  }

  @Test public void m51ExternalAudio() throws Exception {
    File file = tmp.newFile("unit.MP3");
    Files.write(file.toPath(), new byte[]{1,2,3});
    File copy = RecordingShare.shareCopy(file, tmp.newFolder());
    assertArrayEquals(Files.readAllBytes(file.toPath()), Files.readAllBytes(copy.toPath()));
    assertEquals("audio/mpeg", RecordingShare.audioMime(copy.getPath()));
    assertEquals("audio/wav", RecordingShare.audioMime("unit.wav"));
  }

  @Test public void m52SamePathNewRecording() throws Exception {
    File audio = tmp.newFile();
    Files.write(audio.toPath(), new byte[]{1,1});
    JSONObject row = new JSONObject().put("sourceSignature", LocalStore.signature(audio));
    assertTrue(Recordings.sameRecording(row, audio));
    long at = audio.lastModified();
    Files.write(audio.toPath(), new byte[]{1,2});
    audio.setLastModified(at);
    assertFalse(Recordings.sameRecording(row, audio));
  }

  @Test public void m53NeverReplaceRecording() throws Exception {
    File busy = tmp.newFile("busy.m4a");
    Files.write(busy.toPath(), new byte[]{1});
    File stage = tmp.newFile();
    Files.write(stage.toPath(), new byte[]{2});
    File dest = Recordings.publish(null, stage, busy);
    assertNotEquals(dest, busy);
    assertEquals(1, Files.readAllBytes(busy.toPath())[0]);
    assertEquals(2, Files.readAllBytes(dest.toPath())[0]);
  }

  @Test public void m54CancelAiOnly() throws Exception {
    String src = source("InboxActivity");
    assertTrue(src.contains("dispatcher(aiDispatcher)"));
    assertTrue(src.contains("aiJob.cancel(true)"));
    assertTrue(src.contains("aiDispatcher.cancelAll()"));
    assertFalse(src.contains("AiSearch.HTTP.dispatcher().cancelAll()"));
  }

  @Test public void m55DriveReadLimit() throws Exception {
    assertTrue(Search.withinLimit(Drive.MAX_TEXT));
    assertFalse(Search.withinLimit(Drive.MAX_TEXT + 1));
    assertFalse(Search.withinLimit(-1));
  }

  @Test public void m56VisibleFailure() throws Exception {
    assertTrue(ScreenNotice.important("저장 실패"));
    assertTrue(ScreenNotice.important("수정을 보류했어요"));
    assertFalse(ScreenNotice.important("수정했어요"));
    assertTrue(source("ChatBase").contains("ScreenNotice.show"));
  }

  @Test public void releaseLiveAndPool() throws Exception {
    assertTrue(source("Recorder").contains("if (!recording && !finalizing) live = null"));
    assertTrue(source("InboxActivity").contains("recPool.shutdownNow()"));
  }

  @Test public void boundedFileLocks() {
    FileLocks locks = new FileLocks();
    Set<Object> all = new HashSet<>();
    for (int n = 0; n < 4096; n++) all.add(locks.forFile(new File("f" + n)));
    assertTrue(all.size() <= 128);
    assertSame(locks.forFile(new File("same")), locks.forFile(new File("same")));
  }

  @Test public void noPollingWhenPaused() throws Exception {
    assertTrue(source("RoomActivity").contains("!player.isPlaying() || !playbackVisible"));
  }

  @Test public void rescueLegacyPcm() throws Exception {
    File cache = tmp.newFolder(), dir = tmp.newFolder();
    Files.write(new File(cache, "rec_pcm_1.pcm").toPath(), new byte[]{1,2});
    assertEquals(1, Recorder.collectRecovery(cache, dir));
    assertTrue(new File(dir, "rec_pcm_1.pcm.pending").isFile());
    assertEquals(1, Recorder.collectRecovery(cache, dir));
  }

  @Test public void m06ExplicitRetry() throws Exception {
    assertTrue(Backup.skipForRequest(true, false));
    assertFalse(Backup.skipForRequest(true, true));
    assertFalse(FullRetranscribe.skipAutoForDuration(false, 1800));
  }

  @Test public void m07ActivationDate() throws Exception {
    assertEquals(0, AiKeys.activationTime(true, false, 100, 200));
    assertEquals(0, AiKeys.activationTime(false, true, 100, 200));
    assertEquals(200, AiKeys.activationTime(true, true, 0, 200));
    assertEquals(100, AiKeys.activationTime(true, true, 100, 200));
  }

  @Test public void m08MatchById() throws Exception {
    JSONObject a = new JSONObject().put("id", "a").put("name", "unit.m4a").put("size", 1);
    JSONObject b = new JSONObject(a.toString()).put("id", "b");
    JSONObject t = new JSONObject().put("id", "t").put("name", "unit.m4a.txt").put("size", 1);
    assertSame(t, new DriveTranscripts(Arrays.asList(a,t)).match("unit.m4a","a"));
    assertNull(new DriveTranscripts(Arrays.asList(a,b,t)).match("unit.m4a","a"));
    t.put("appProperties", new JSONObject().put("audioId","b"));
    DriveTranscripts index = new DriveTranscripts(Arrays.asList(a,b,t));
    assertNull(index.match("unit.m4a","a"));
    assertSame(t, index.match("unit.m4a","b"));
    t.put("size", 0);
    assertNull(new DriveTranscripts(Arrays.asList(b,t)).match("unit.m4a","b"));
  }

  @Test public void m09SingleCharge() throws Exception {
    assertTrue(DriveTranscripts.claim("a","x"));
    try {
      assertFalse(DriveTranscripts.claim("a","x"));
      assertTrue(DriveTranscripts.claim("b","x"));
    } finally {
      DriveTranscripts.release("a","x");
      DriveTranscripts.release("b","x");
    }
  }

  @Test public void m10NoPenaltyOnStop() throws Exception {
    assertTrue(BacklogWorker.temporaryFailure(new IOException("Canceled")));
    assertTrue(BacklogWorker.temporaryFailure(new java.net.SocketTimeoutException()));
    assertFalse(BacklogWorker.temporaryFailure(new IOException("invalid format")));
  }

  @Test public void m11AudioWithoutText() throws Exception {
    String id = DriveTranscripts.audioOnly("unit");
    assertEquals("unit", DriveTranscripts.audio(id));
    assertFalse(LocalStore.isLocal(id));
    assertEquals(Collections.singletonList("unit"), CallDelete.driveTargets(id, "unit"));
    assertFalse(DriveTranscripts.audioOnlyId("unit"));
  }

  @Test public void m12SharedAudioFormats() throws Exception {
    for (String ext : Arrays.asList("M4B","AMR-WB","aiff","3gpp","m4a","ogg")) {
      String name = "unit." + ext;
      assertTrue(RecordingTree.candidate(new File(name)));
      assertTrue(LocalStore.isAudioName(name));
      assertEquals("unit", Transcript.stem(name + ".txt"));
    }
    assertFalse(LocalStore.isAudioName("unit.txt"));
  }

  @Test public void m13OnlyMatchedRecording() throws Exception {
    Set<String> selected = Collections.singleton("audio-a");
    assertTrue(Recordings.recordedAudio(selected, "audio-a"));
    assertFalse(Recordings.recordedAudio(selected, "audio-b"));
    assertFalse(Recordings.recordedAudio(selected, ""));
  }

  @Test public void m14TextBeforeAudio() throws Exception {
    List<String> moved = new ArrayList<>();
    List<String> ids = Arrays.asList("text","audio");
    assertEquals(CallDelete.DELETED_FAILED, CallDelete.trashInOrder(ids, id -> { moved.add(id); return false; }));
    assertEquals(Collections.singletonList("text"), moved);
    assertEquals(CallDelete.DELETED_PARTIAL, CallDelete.trashInOrder(ids, id -> id.equals("text")));
  }

  @Test public void m15MissingIsUnconfirmed() throws Exception {
    assertEquals(CallDelete.DELETED_FAILED, CallDelete.trashInOrder(
        Collections.singletonList("text"), id -> { throw new IOException("HTTP 404"); }));
    assertEquals(CallDelete.DELETED_FULL, CallDelete.trashInOrder(Collections.singletonList("text"), id -> true));
  }

  @Test public void m16RequireVerifiedAudio() throws Exception {
    String hash = Briefing.fingerprint("unit");
    assertFalse(LocalAudio.matches("a", "b", hash, "", hash));
    assertFalse(LocalAudio.matches("a", "a", hash, Briefing.fingerprint("other"), hash));
    assertTrue(LocalAudio.matches("a", "a", hash, "", hash));
    assertTrue(LocalAudio.matches("a", "", hash, hash, ""));
  }

  @Test public void m17LocalDeleteRefusesDirectory() throws Exception {
    File folder = tmp.newFolder();
    assertFalse(LocalStore.removeOriginal(folder));
    assertTrue(folder.exists());
    File audio = tmp.newFile();
    assertTrue(LocalStore.removeOriginal(audio));
    assertTrue(LocalStore.removeOriginal(audio));
  }

  @Test public void m18ConditionalWritesOnly() throws Exception {
    assertFalse(BubbleEdit.strongTag(null));
    assertFalse(BubbleEdit.strongTag("W/\"unit\""));
    assertFalse(BubbleEdit.strongTag("*"));
    assertTrue(BubbleEdit.strongTag("\"unit\""));
  }

  @Test public void m19ResolveOnlyComparedRevision() throws Exception {
    PendingEdits.Item snapshot = new PendingEdits.Item("id","before","local",1);
    snapshot.conflict = true;
    List<PendingEdits.Item> items = PendingEdits.decode(PendingEdits.encode(Arrays.asList(snapshot)));
    items.get(0).text = "newer";
    assertFalse(PendingEdits.resolve(items, snapshot, "remote", true));
    items.get(0).text = "local";
    assertTrue(PendingEdits.resolve(items, snapshot, "remote", true));
    assertEquals("remote",items.get(0).base);
    assertEquals("local",items.get(0).text);
    assertFalse(items.get(0).conflict);
    items.get(0).conflict = true;
    assertTrue(PendingEdits.resolve(items,items.get(0),"remote",false));
    assertTrue(items.isEmpty());
  }

  @Test public void m20CompleteCacheOnly() throws Exception {
    assertFalse(InboxSync.replaceCache(1,1,1,2));
    assertFalse(InboxSync.replaceCache(1,2,2,2));
    assertTrue(InboxSync.replaceCache(1,1,2,2));
    assertTrue(InboxSync.replaceCache(1,1,0,0));
  }

  @Test public void m29SummaryOnlyKeepsRaw() throws Exception {
    String original = "요약: old\r\n길이: 77초\r\n" + Transcript.SEPARATOR_LINE + "\r\n[01:12] 화자 3: unit\r\n";
    String body = Transcript.dialogue(new Transcript(original));
    assertEquals(original.replace("old", "new"), SpeechEngines.manualEdit(original, "new", body));
    assertTrue(SpeechEngines.manualEdit(original, "old", body + "X").contains("[01:12] 화자 3: unitX"));
  }

  @Test public void m30PreviewNotSummary() throws Exception {
    String body = Transcript.SEPARATOR_LINE + "\n[00:00] 나: unit";
    assertTrue(SummaryBackfillPolicy.needsSummary("요약: unit\n" + body));
    assertFalse(SummaryBackfillPolicy.needsSummary("요약: abstract\n" + body));
    assertFalse(SummaryBackfillPolicy.needsSummary(Gemini.markPartial("요약: unit\n" + body)));
    assertFalse(source("InboxActivity").contains("sum = saved"));
  }

  @Test public void m31RejectMalformedCorrection() throws Exception {
    assertTrue(ContextCorrect.checkedReply("{\"changes\":[]}").isEmpty());
    assertThrows(IOException.class, () -> ContextCorrect.checkedReply("{}"));
    assertThrows(IOException.class, () -> ContextCorrect.checkedReply("invalid"));
    assertThrows(IOException.class, () -> ContextCorrect.checkedReply("[{}]"));
  }

  @Test public void m32SelectRepeatedText() throws Exception {
    String raw = "요약: unit\n" + Transcript.SEPARATOR_LINE + "\n[00:00] 나: unit\n[00:03] 상대: unit";
    List<Integer> hits = ContextCorrect.positions(raw, "unit");
    assertEquals(2, hits.size());
    assertEquals(raw, ContextCorrect.applyConfirmed(raw, "unit", "edit"));
    assertEquals(raw.substring(0,raw.lastIndexOf("unit")) + "edit",
        ContextCorrect.replaceAt(raw,"unit","edit",hits.get(1)));
  }

  @Test public void m33NoStaleTemplateMixing() throws Exception {
    Briefing.Data old = new Briefing.Data();
    old.fp = Briefing.fingerprint("unit");
    old.todos.add("old");
    old.briefing.add("same");
    Briefing.Data next = Briefing.parse("{\"agenda\":[\"unit\"],\"todos\":[]}", "meeting");
    next.fp = Briefing.fingerprint("changed");
    Briefing.mergeCurrent(next,old);
    assertTrue(next.briefing.isEmpty());
    assertFalse(Briefing.matches(old,"changed"));
    next.fp = old.fp;
    Briefing.mergeCurrent(next,old);
    assertTrue(next.todos.isEmpty());
    assertEquals(old.briefing, next.briefing);
  }

  @Test public void m34CoverMeetingEnd() throws Exception {
    String raw = "요약: private\n" + Transcript.SEPARATOR_LINE + "\nstart" + "a".repeat(26000)
        + "center" + "b".repeat(26000) + "end";
    String sample = Briefing.transcriptForAi(raw);
    assertTrue(sample.length() <= SummaryBackfillPolicy.MAX_INPUT_CHARS);
    assertTrue(sample.startsWith("start"));
    assertTrue(sample.contains("center"));
    assertTrue(sample.endsWith("end"));
    assertFalse(sample.contains("private"));
  }
}

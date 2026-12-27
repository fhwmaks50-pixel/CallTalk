package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class V124RegressionTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static String source(String path) throws Exception {
    File main = new File("src/main");
    if (!main.isDirectory()) main = new File("app/src/main");
    return new String(Files.readAllBytes(new File(main, path).toPath()), StandardCharsets.UTF_8);
  }

  private static String javaSource(String name) throws Exception {
    return source("java/kr/hyuni/callbackup/" + name + ".java");
  }

  @Test public void h01EncoderDrainsUntilBufferOrBound() {
    AtomicInteger drained = new AtomicInteger();
    assertEquals(2, Recorder.retryInput(() -> drained.get() == 3 ? 2 : -1,
        drained::incrementAndGet, () -> false));
    assertEquals(3, drained.get());
    drained.set(0);
    assertEquals(-1, Recorder.retryInput(() -> -1, drained::incrementAndGet, () -> false));
    assertEquals(50, drained.get());
  }

  @Test public void h01RejectsUnplayableOrTruncatedResult() {
    assertTrue(Recorder.verifiedLength(80000, 160000, 5064));
    assertFalse(Recorder.verifiedLength(80000, 160000, 0));
    assertFalse(Recorder.verifiedLength(80000, 160000, 4000));
  }

  @Test public void h02ShortWritesCannotBeCountedAsFullDuration() {
    assertFalse(Recorder.verifiedLength(80000, 159998, 5000));
    assertFalse(Recorder.verifiedLength(80000, 160001, 5000));
    assertFalse(Recorder.verifiedLength(0, 0, 0));
  }

  @Test public void h03InterruptedCaptureRemainsDiscoverable() throws Exception {
    tmp.newFile("unused.pcm");
    tmp.newFile("unfinished.pcm.pending");
    Files.write(tmp.newFile("unfinished.pcm").toPath(), new byte[] {1, 2});
    assertEquals(1, Recorder.recoveryCount(tmp.getRoot()));
  }

  @Test public void h03StopOnlyRequestsFinalization() throws Exception {
    String recorder = javaSource("Recorder");
    assertFalse(recorder.contains(".stopService("));
    assertTrue(recorder.contains(".setAction(ACTION_STOP)"));
    String finish = recorder.substring(recorder.indexOf("private void finalizeRecording"));
    assertTrue(finish.indexOf("Recordings.add(this") > 0);
    assertTrue(finish.indexOf("stopSelf()") > finish.indexOf("Recordings.add(this"));
    assertTrue(finish.contains("if (complete && pcm.delete())"));
  }

  @Test public void h04CloudRequiresConsentWhileLocked() throws Exception {
    assertFalse(AiGuard.autoTranscribeAllowed(true, true, "engine", true, true));
    assertTrue(AiGuard.explicitSendAllowed(true, true));
    assertFalse(AiGuard.explicitSendAllowed(false, true));
    for (String unit : Arrays.asList("Recorder", "FullRetranscribe", "LiveTranscriber", "RoomActivity"))
      assertTrue(unit, javaSource(unit).contains("NewCallPipeline.isLocalOnly("));
    assertTrue(javaSource("RoomActivity").contains("confirmed && !auto"));
  }

  @Test public void h05OnlyPhoneWarnsOfIrreversibleLoss() {
    assertTrue(CallDelete.notice(true, false).contains("영구 삭제"));
    assertFalse(CallDelete.notice(false, true).contains("영구 삭제"));
    assertTrue(CallDelete.notice(true, true).contains("영구 삭제"));
    assertTrue(CallDelete.notice(true, true).contains("Drive 휴지통"));
  }

  @Test public void h06OnlyPrivateComponentAcceptsWidgetStart() throws Exception {
    String manifest = source("AndroidManifest.xml");
    for (String component : Arrays.asList("WidgetRecordingActivity", "WidgetStartReceiver")) {
      int at = manifest.indexOf("android:name=\"." + component + "\"");
      assertTrue(at >= 0);
      assertTrue(manifest.substring(at, manifest.indexOf(">", at)).contains("android:exported=\"false\""));
    }
    String launch = javaSource("InboxActivity");
    assertFalse(launch.contains("getBooleanExtra(\"autoRecord\""));
    assertTrue(launch.contains("instanceof WidgetRecordingActivity"));
    assertTrue(javaSource("WidgetStartReceiver").contains("new Intent(context, WidgetRecordingActivity.class)"));
  }

  @Test public void h07OffAndDailyCapApplyToBothPipelines() throws Exception {
    assertFalse(ContextCorrector.canClaim(false, 0));
    assertTrue(ContextCorrector.canClaim(true, ContextCorrector.DAILY_LIMIT - 1));
    assertFalse(ContextCorrector.canClaim(true, ContextCorrector.DAILY_LIMIT));
    for (String unit : Arrays.asList("NewCallPipeline", "FullRetranscribe"))
      assertTrue(javaSource(unit).contains("ContextCorrector.ask(v,"));
  }

  @Test public void h08MissingIndexAndBrokenIndexDiffer() throws Exception {
    File file = new File(tmp.getRoot(), "index");
    assertTrue(Recordings.checkedItems(file).isEmpty());
    for (String data : Arrays.asList("", "{}", "{\"items\":[{}]}", "{\"items\":[]}broken")) {
      Files.write(file.toPath(), data.getBytes(StandardCharsets.UTF_8));
      assertThrows(IllegalStateException.class, () -> Recordings.checkedItems(file));
    }
  }

  @Test public void h08InaccessibleAudioDoesNotInvalidateExclusion() throws Exception {
    File file = tmp.newFile();
    String path = new File(tmp.getRoot(), "offline.m4a").getAbsolutePath();
    JSONObject row = new JSONObject().put("id", "local:abc").put("path", path);
    Files.write(file.toPath(), ("{\"items\":[" + row + "]}").getBytes(StandardCharsets.UTF_8));
    assertEquals(path, Recordings.checkedItems(file).get(0).getString("path"));
    assertTrue(javaSource("Recordings").contains("if (!writeItems(c, items)) return \"\""));
  }

  @Test public void h10FolderOwnerMustMatchActiveAccount() throws Exception {
    JSONObject owner = new JSONObject().put("role", "owner").put("type", "user").put("emailAddress", "A");
    assertTrue(ShareCheck.isOwn(owner, "a"));
    assertFalse(ShareCheck.isOwn(owner, "B"));
    assertFalse(ShareCheck.isOwn(new JSONObject(), "a"));
    assertFalse(ShareCheck.isOwn(owner.put("type", "group"), "a"));
  }

  @Test public void h11StopBlocksDispatchButKeepsEligibleCallRequested() {
    assertTrue(Backup.shouldAutoTranscribe(true, false, false, true));
    assertFalse(Backup.canRunRequested(true, false, true));
    assertTrue(Backup.canRunRequested(true, false, false));
    assertFalse(Backup.shouldAutoTranscribe(false, false, false, true));
    assertFalse(Backup.canRunRequested(false, true, false));
  }

  @Test public void h12OrdinarySuggestionOmitsNumberInHeaderAndBody() {
    String prompt = ContactAliases.privatePrompt(false, "010-0000-0000  01000000000");
    assertFalse(prompt.contains("010"));
    assertTrue(prompt.contains("비공개"));
  }

  @Test public void h12UnknownContactsAreNotConfirmedUnsaved() {
    assertFalse(AliasStore.confirmedUnsaved((Set<String>) null, "test"));
    assertFalse(AliasStore.confirmedUnsaved(Collections.singleton("test"), "test"));
    assertTrue(AliasStore.confirmedUnsaved(Collections.emptySet(), "test"));
  }

  @Test public void h13NoImplicitOrUnrelatedSearchPayload() throws Exception {
    assertEquals("", AiSearch.matchingText("alpha", new String[]{"beta"}));
    assertEquals("", AiSearch.matchingText("alpha", new String[]{"a"}));
    assertEquals("ALPHA", AiSearch.matchingText("ALPHA", new String[]{"alpha"}));
    String source = javaSource("InboxActivity");
    assertFalse(source.contains("scheduleAi("));
    assertTrue(source.contains("summary.isEmpty() && snippet.isEmpty()"));
  }

  @Test public void h14RevokingOneEngineInvalidatesOnlyItsQueue() {
    long old = AiGuard.generation("sample");
    long other = AiGuard.generation("other");
    AiGuard.invalidate("sample");
    assertNotEquals(old, AiGuard.generation("sample"));
    assertEquals(other, AiGuard.generation("other"));
  }

  @Test public void h14RevokedRequestNeverReachesNetwork() {
    OkHttpClient http = AiGuard.guardedClient(new OkHttpClient(), "sample", () -> false);
    Request request = new Request.Builder().url(AiSearch.OPENAI_CHAT_URL).build();
    IOException error = assertThrows(IOException.class, () -> http.newCall(request).execute());
    assertEquals("AI disabled", error.getMessage());
  }

  @Test public void h15UndoDuringUploadSurvivesRestartAndRebases() throws Exception {
    File file = new File(tmp.getRoot(), "queue");
    List<PendingEdits.Item> q = PendingEdits.put(null, "doc", "a", "b");
    q.get(0).sending = "b";
    assertTrue(PendingEdits.save(file, PendingEdits.put(q, "doc", "b", "a")));
    q = PendingEdits.checked(file);
    assertTrue(PendingEdits.reconcile(q, "doc", "b"));
    assertEquals("b", q.get(0).base);
    assertEquals("a", q.get(0).text);
    assertFalse(PendingEdits.reconcile(q, "doc", "a"));
    assertTrue(q.isEmpty());
  }

  @Test public void h15UnknownRemoteCannotClearNewerEdit() {
    List<PendingEdits.Item> q = PendingEdits.put(null, "doc", "a", "c");
    q.get(0).sending = "b";
    assertThrows(IOException.class, () -> PendingEdits.reconcile(q, "doc", "external"));
    assertEquals("c", q.get(0).text);
  }

  @Test public void h16CorruptQueueAndRecoveryCopyRemainIntact() throws Exception {
    File file = tmp.newFile("queue");
    byte[] data = "{\"version\":1,\"items\":[{}]}".getBytes(StandardCharsets.UTF_8);
    Files.write(file.toPath(), data);
    assertThrows(IOException.class, () -> PendingEdits.checked(file));
    assertFalse(PendingEdits.save(file, new ArrayList<>()));
    assertArrayEquals(data, Files.readAllBytes(file.toPath()));
    assertArrayEquals(data, Files.readAllBytes(new File(tmp.getRoot(), "queue.recovery").toPath()));
  }

  @Test public void h16NormalEmptyQueueIsWritable() throws Exception {
    File file = new File(tmp.getRoot(), "queue");
    assertTrue(PendingEdits.checked(file).isEmpty());
    assertTrue(PendingEdits.save(file, new ArrayList<>()));
    assertTrue(PendingEdits.checked(file).isEmpty());
  }

  @Test public void h17StaleEditDoesNotOverwriteNewTranscript() throws Exception {
    File file = tmp.newFile("text"), marker = new File(tmp.getRoot(), "deleted");
    assertTrue(LocalStore.saveFile(file, "new"));
    assertFalse(LocalStore.saveIfUnchanged(file, marker, "old", "draft"));
    assertEquals("new", Recordings.readText(file));
    assertTrue(LocalStore.saveIfUnchanged(file, marker, "new", "rebased"));
  }

  @Test public void h18DeletedTranscriptCannotBeRecreatedEvenFromEmptyBase() throws Exception {
    File marker = LocalStore.tombstone(tmp.getRoot(), "local:abc");
    File file = new File(tmp.getRoot(), "text");
    assertTrue(LocalStore.saveFile(marker, "1"));
    assertFalse(LocalStore.saveIfUnchanged(file, marker, "", "late"));
    assertFalse(file.exists());
    assertTrue(javaSource("Briefing").contains("LocalStore.deleted(c, id)"));
  }
}

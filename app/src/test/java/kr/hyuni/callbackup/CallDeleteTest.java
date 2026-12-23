package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CallDeleteTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void driveTargetsTrashTranscriptAndAudioOnce() {
    // 대화 정리본(.txt) → 오디오 순서로 둘 다 지운다.
    assertEquals(Arrays.asList("txt1", "audio1"), CallDelete.driveTargets("txt1", "audio1"));
    // 같은 id·빈 값은 중복으로 넣지 않는다.
    assertEquals(Arrays.asList("txt1"), CallDelete.driveTargets("txt1", "txt1"));
    assertEquals(Arrays.asList("txt1"), CallDelete.driveTargets("txt1", ""));
    // 로컬 모드의 오디오 경로·local: id 는 Drive 삭제 대상이 아니다.
    assertEquals(
        Arrays.asList("txt1"),
        CallDelete.driveTargets("txt1", "/storage/emulated/0/Recordings/Call/a.m4a"));
    assertEquals(
        Collections.emptyList(),
        CallDelete.driveTargets("local:abc123", "/storage/emulated/0/Recordings/Call/a.m4a"));
  }

  @Test
  public void cacheCleanupRemovesOnlyDeletedCall() throws Exception {
    File cache = new File(tmp.getRoot(), "inbox_cache.json");
    List<InboxCache.Item> items = new ArrayList<>();
    items.add(
        new InboxCache.Item("txt1", "20261223_1710.m4a.txt", "010", "audio1", 100, "v1", 1, "preview1"));
    items.add(
        new InboxCache.Item("txt2", "20261223_1800.m4a.txt", "010", "audio2", 200, "v2", 2, "preview2"));
    assertTrue(InboxCache.save(cache, "me@example.com", items));

    Set<String> ids = CallDelete.idsOf("txt1");
    List<InboxCache.Item> kept =
        CallDelete.withoutItems(InboxCache.load(cache, "me@example.com"), ids);
    assertEquals(1, kept.size());
    assertEquals("txt2", kept.get(0).id);
    assertTrue(InboxCache.save(cache, "me@example.com", kept));
    List<InboxCache.Item> reloaded = InboxCache.load(cache, "me@example.com");
    assertEquals(1, reloaded.size());
    assertEquals("20261223_1800.m4a.txt", reloaded.get(0).name);
  }

  @Test
  public void outcomeDistinguishesPartialSuccess() {
    // 정리본(.txt)조차 못 지웠으면 실패.
    assertEquals(CallDelete.DELETED_FAILED, CallDelete.outcome(false, false));
    assertEquals(CallDelete.DELETED_FAILED, CallDelete.outcome(false, true));
    // 정리본은 지웠지만 오디오가 남았으면 부분 성공(캐시 정리·재업로드 억제는 수행).
    assertEquals(CallDelete.DELETED_PARTIAL, CallDelete.outcome(true, false));
    // 둘 다 지웠으면 전체 성공.
    assertEquals(CallDelete.DELETED_FULL, CallDelete.outcome(true, true));
  }

  @Test
  public void pendingEditsAreDroppedForDeletedCallOnly() {
    List<PendingEdits.Item> pending = new ArrayList<>();
    pending.add(new PendingEdits.Item("txt1", "base1", "edit1", 1));
    pending.add(new PendingEdits.Item("txt2", "base2", "edit2", 2));
    List<PendingEdits.Item> kept = CallDelete.withoutPending(pending, CallDelete.idsOf("txt1"));
    assertEquals(1, kept.size());
    assertEquals("txt2", kept.get(0).id);
  }

  @Test
  public void versionOfFindsDeletedCallPreviewVersion() {
    String v1 = "a".repeat(64), v2 = "b".repeat(64);
    List<InboxCache.Item> items = new ArrayList<>();
    items.add(
        new InboxCache.Item("txt1", "20261223_1710.m4a.txt", "010", "audio1", 100, v1, 1, "preview1"));
    items.add(
        new InboxCache.Item("txt2", "20261223_1800.m4a.txt", "010", "audio2", 200, v2, 2, "preview2"));
    assertEquals(v1, CallDelete.versionOf(items, "txt1"));
    assertEquals(v2, CallDelete.versionOf(items, "txt2"));
    assertEquals("", CallDelete.versionOf(items, "missing"));
    assertEquals("", CallDelete.versionOf(items, ""));
    assertEquals("", CallDelete.versionOf(null, "txt1"));
  }

  @Test
  public void versionForFallsBackToCallerVersionWhenCacheMisses() {
    String v1 = "a".repeat(64), v2 = "b".repeat(64);
    List<InboxCache.Item> items = new ArrayList<>();
    items.add(
        new InboxCache.Item("txt1", "20261223_1710.m4a.txt", "010", "audio1", 100, v1, 1, "preview1"));
    // 목록 캐시에 있으면 그 버전을 먼저 쓴다.
    assertEquals(v1, CallDelete.versionFor(items, "txt1", v2));
    // 목록 캐시에서 못 찾으면 호출부가 알고 있는 버전으로 폴백한다.
    assertEquals(v2, CallDelete.versionFor(items, "gone", v2));
    assertEquals(v2, CallDelete.versionFor(new ArrayList<>(), "gone", " " + v2 + " "));
    // 둘 다 없거나 잘못된 버전이면 빈 문자열(지우지 않음).
    assertEquals("", CallDelete.versionFor(items, "gone", ""));
    assertEquals("", CallDelete.versionFor(items, "gone", null));
    assertEquals("", CallDelete.versionFor(items, "gone", "not-a-version"));
  }

  @Test
  public void removePreviewsDeletesPermanentAndLegacyForThatVersion() throws Exception {
    File files = new File(tmp.getRoot(), "files"), cache = new File(tmp.getRoot(), "cache");
    String v1 = "a".repeat(64), v2 = "b".repeat(64);
    assertTrue(TranscriptStore.save(files, v1, "지울 것".getBytes("UTF-8")));
    assertTrue(TranscriptStore.saveLegacy(cache, v1, "지울 것".getBytes("UTF-8")));
    assertTrue(TranscriptStore.save(files, v2, "남길 것".getBytes("UTF-8")));

    assertTrue(CallDelete.removePreviews(files, cache, v1));
    assertFalse(TranscriptStore.hasPermanent(files, v1));
    assertFalse(TranscriptStore.legacy(cache, v1).exists());
    assertTrue(TranscriptStore.hasPermanent(files, v2));
    // 버전이 없거나 잘못됐으면 아무것도 지우지 않는다.
    assertFalse(CallDelete.removePreviews(files, cache, ""));
    assertFalse(CallDelete.removePreviews(files, cache, null));
    assertFalse(CallDelete.removePreviews(files, cache, "bad"));
  }
}

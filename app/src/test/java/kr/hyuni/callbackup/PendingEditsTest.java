package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PendingEditsTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void queueRoundTripPersistsBaseAndText() throws Exception {
    File f = new File(tmp.getRoot(), "pending_edits.json");
    List<PendingEdits.Item> items = new ArrayList<>();
    items = PendingEdits.put(items, "file-1", "원본", "수정본");
    items = PendingEdits.put(items, "file-2", "둘", "둘수정");
    assertTrue(PendingEdits.save(f, items));

    List<PendingEdits.Item> back = PendingEdits.load(f);
    assertEquals(2, back.size());
    PendingEdits.Item one = PendingEdits.find(back, "file-1");
    assertNotNull(one);
    assertEquals("원본", one.base);
    assertEquals("수정본", one.text);
    assertEquals("둘수정", PendingEdits.find(back, "file-2").text);
    assertFalse(new File(tmp.getRoot(), "pending_edits.json.tmp").exists());
  }

  @Test
  public void repeatedEditsKeepOriginalBase() {
    List<PendingEdits.Item> items = new ArrayList<>();
    items = PendingEdits.put(items, "id", "remote-v1", "local-1");
    items = PendingEdits.put(items, "id", "local-1", "local-2");
    assertEquals(1, items.size());
    assertEquals("remote-v1", items.get(0).base);
    assertEquals("local-2", items.get(0).text);
  }

  @Test
  public void editBackToRemoteRemovesMarker() {
    List<PendingEdits.Item> items = new ArrayList<>();
    items = PendingEdits.put(items, "id", "remote", "local");
    items = PendingEdits.put(items, "id", "local", "remote");
    assertTrue(items.isEmpty());
    // A no-op edit never creates a marker.
    assertTrue(PendingEdits.put(new ArrayList<>(), "id", "same", "same").isEmpty());
  }

  @Test
  public void removeOnlyClearsMatchingUploadedText() {
    List<PendingEdits.Item> items = new ArrayList<>();
    items = PendingEdits.put(items, "id", "remote", "local-1");
    items = PendingEdits.put(items, "id", "local-1", "local-2");
    // An older upload result must not clear a newer local edit.
    assertEquals(1, PendingEdits.remove(items, "id", "local-1").size());
    assertTrue(PendingEdits.remove(items, "id", "local-2").isEmpty());
    assertEquals(1, PendingEdits.remove(items, "other", "local-2").size());
  }

  @Test
  public void attemptsIncrementAndPersist() throws Exception {
    File f = new File(tmp.getRoot(), "pending_edits.json");
    List<PendingEdits.Item> items = new ArrayList<>();
    items = PendingEdits.put(items, "id", "remote", "local");
    items = PendingEdits.fail(items, "id");
    items = PendingEdits.fail(items, "id");
    assertTrue(PendingEdits.save(f, items));
    assertEquals(2, PendingEdits.load(f).get(0).attempts);
    // A newer edit resets the attempt counter.
    items = PendingEdits.put(PendingEdits.load(f), "id", "local", "local-2");
    assertEquals(0, items.get(0).attempts);
  }

  @Test
  public void rejectsBrokenOrEmptyData() {
    assertTrue(PendingEdits.decode(null).isEmpty());
    assertTrue(PendingEdits.decode("{broken").isEmpty());
    assertTrue(PendingEdits.decode("{\"version\":99,\"items\":[]}").isEmpty());
    assertEquals("", PendingEdits.encode(null));
    assertTrue(PendingEdits.load(new File(tmp.getRoot(), "missing.json")).isEmpty());
  }

  @Test
  public void rebaseMovesNewerEditsBaseToVerifiedUpload() {
    List<PendingEdits.Item> items = new ArrayList<>();
    items = PendingEdits.put(items, "id", "A", "B");
    items = PendingEdits.put(items, "id", "B", "C");
    assertEquals("A", items.get(0).base);
    // B 업로드 검증 후 남아 있는 C의 기준 원문을 B로 옮긴다.
    List<PendingEdits.Item> next = PendingEdits.rebase(items, "id", "B");
    assertEquals("B", next.get(0).base);
    assertEquals("C", next.get(0).text);
    // 같은 항목이 이미 업로드된 텍스트와 같으면 기준을 건드리지 않는다.
    List<PendingEdits.Item> same = PendingEdits.rebase(items, "id", "C");
    assertEquals("A", same.get(0).base);
    assertEquals("A", items.get(0).base);
  }

  @Test
  public void conflictFlagPersistsAndClearsOnNewEdit() throws Exception {
    File f = new File(tmp.getRoot(), "pending_edits.json");
    List<PendingEdits.Item> items = PendingEdits.put(new ArrayList<>(), "id", "A", "B");
    items = PendingEdits.conflict(items, "id");
    assertTrue(PendingEdits.save(f, items));
    assertTrue(PendingEdits.load(f).get(0).conflict);
    // 새 편집을 넣으면 충돌 표시를 지우고 다시 시도한다.
    items = PendingEdits.put(PendingEdits.load(f), "id", "B", "C");
    assertFalse(items.get(0).conflict);
    // rebase로 정리된 항목도 충돌 표시가 사라진다.
    items = PendingEdits.conflict(items, "id");
    assertFalse(PendingEdits.rebase(items, "id", "B").get(0).conflict);
  }

}

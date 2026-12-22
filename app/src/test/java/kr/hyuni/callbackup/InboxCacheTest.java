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

public class InboxCacheTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  static List<InboxCache.Item> sample() {
    return Arrays.asList(
        new InboxCache.Item(
            "id-1",
            "통화 녹음 사장님_261221_213023.m4a.txt",
            "사장님",
            "audio-1",
            123456,
            "a".repeat(64),
            1766320223000L,
            "샘플식당 예약 확인 통화"),
        new InboxCache.Item(
            "id-2",
            "통화 녹음 01012345678_230307_094200.m4a.txt",
            "01012345678",
            "",
            0,
            "",
            1678149720000L,
            ""));
  }

  @Test
  public void roundTrip() {
    List<InboxCache.Item> items = sample();
    String body = InboxCache.encode("user@example.com", items);
    assertTrue(body.length() > 0);
    List<InboxCache.Item> back = InboxCache.decode(body, "user@example.com");
    assertEquals(2, back.size());
    for (int i = 0; i < items.size(); i++) {
      InboxCache.Item a = items.get(i), b = back.get(i);
      assertEquals(a.id, b.id);
      assertEquals(a.name, b.name);
      assertEquals(a.title, b.title);
      assertEquals(a.audio, b.audio);
      assertEquals(a.size, b.size);
      assertEquals(a.version, b.version);
      assertEquals(a.date, b.date);
      assertEquals(a.preview, b.preview);
    }
  }

  @Test
  public void ownerMustMatch() {
    String body = InboxCache.encode("user@example.com", sample());
    assertTrue(InboxCache.decode(body, "other@gmail.com").isEmpty());
    assertTrue(InboxCache.decode(body, "").isEmpty());
  }

  @Test
  public void rejectsCorruptOrForeignData() throws Exception {
    assertTrue(InboxCache.decode(null, "a").isEmpty());
    assertTrue(InboxCache.decode("", "a").isEmpty());
    assertTrue(InboxCache.decode("{not json", "a").isEmpty());
    assertTrue(InboxCache.decode("[1,2,3]", "a").isEmpty());
    String oldVersion =
        new JSONObject()
            .put("version", InboxCache.VERSION + 1)
            .put("owner", "a")
            .put("items", new JSONArray().put(sample().get(0).json()))
            .toString();
    assertTrue(InboxCache.decode(oldVersion, "a").isEmpty());
  }

  @Test
  public void skipsMalformedEntries() throws Exception {
    JSONArray array = new JSONArray();
    array.put(new JSONObject().put("id", "").put("name", "x.txt"));
    array.put("not an object");
    array.put(sample().get(0).json());
    String body =
        new JSONObject().put("version", InboxCache.VERSION).put("owner", "a").put("items", array).toString();
    List<InboxCache.Item> back = InboxCache.decode(body, "a");
    assertEquals(1, back.size());
    assertEquals("id-1", back.get(0).id);
  }

  @Test
  public void atomicSaveAndOverwrite() throws Exception {
    File file = new File(tmp.getRoot(), "inbox_cache.json");
    assertTrue(InboxCache.save(file, "me", sample()));
    assertEquals(2, InboxCache.load(file, "me").size());
    assertFalse(new File(tmp.getRoot(), "inbox_cache.json.tmp").exists());

    List<InboxCache.Item> smaller = Collections.singletonList(sample().get(1));
    assertTrue(InboxCache.save(file, "me", smaller));
    List<InboxCache.Item> back = InboxCache.load(file, "me");
    assertEquals(1, back.size());
    assertEquals("id-2", back.get(0).id);
    assertFalse(new File(tmp.getRoot(), "inbox_cache.json.tmp").exists());

    assertTrue(InboxCache.load(new File(tmp.getRoot(), "missing.json"), "me").isEmpty());
  }

  @Test
  public void updateReplacesVersionAndPreviewOfOneItem() throws Exception {
    File file = new File(tmp.getRoot(), "inbox_cache.json");
    assertTrue(InboxCache.save(file, "me", sample()));
    assertTrue(InboxCache.update(file, "me", "id-1", "b".repeat(64), "뒤집은 통화"));
    List<InboxCache.Item> back = InboxCache.load(file, "me");
    assertEquals(2, back.size());
    assertEquals("b".repeat(64), back.get(0).version);
    assertEquals("뒤집은 통화", back.get(0).preview);
    assertEquals("id-2", back.get(1).id);
    assertEquals("", back.get(1).preview);
    // Missing id or wrong owner does not touch the cache.
    assertFalse(InboxCache.update(file, "me", "missing", "c".repeat(64), "x"));
    assertFalse(InboxCache.update(file, "other", "id-1", "c".repeat(64), "x"));
    assertEquals("b".repeat(64), InboxCache.load(file, "me").get(0).version);
  }

  @Test
  public void loadIgnoresTruncatedFile() throws Exception {
    File file = new File(tmp.getRoot(), "inbox_cache.json");
    String body = InboxCache.encode("me", sample());
    Files.write(
        file.toPath(),
        body.substring(0, body.length() / 2).getBytes(StandardCharsets.UTF_8));
    assertTrue(InboxCache.load(file, "me").isEmpty());
  }

  @Test
  public void summaryCacheHitsWhenModifiedTimeUnchanged() {
    InboxCache.Item cached =
        new InboxCache.Item(
            "id-1",
            "통화 민수❤️_261221_213023.m4a.txt",
            "민수❤️",
            "audio-1",
            100,
            "a".repeat(64),
            1766320223000L,
            "샘플식당 예약 확인 통화",
            1766320223000L,
            "샘플식당 예약 확인 통화");
    // Same modifiedTime: reuse the saved summary and skip the .txt download.
    assertTrue(InboxCache.reuseSummary(cached, "b".repeat(64), 1766320223000L));
    // modifiedTime changed (edited / corrected / re-transcribed): reload the body.
    assertFalse(InboxCache.reuseSummary(cached, "a".repeat(64), 1766320223999L));
    // Empty or failed previews are never reused.
    cached.preview = "";
    assertFalse(InboxCache.reuseSummary(cached, "a".repeat(64), 1766320223000L));
    cached.preview = "미리보기 실패 · 눌러서 다시 열기";
    assertFalse(InboxCache.reuseSummary(cached, "a".repeat(64), 1766320223000L));
    assertFalse(InboxCache.reuseSummary(null, "a".repeat(64), 1));
  }

  @Test
  public void legacyCacheRowsFallBackToChecksumComparison() {
    InboxCache.Item old = sample().get(0); // modified = 0 from the 8-argument constructor
    assertEquals(0, old.modified);
    assertTrue(InboxCache.reuseSummary(old, "a".repeat(64), 1766320223000L));
    assertFalse(InboxCache.reuseSummary(old, "c".repeat(64), 1766320223000L));
  }

  @Test
  public void modifiedAndSummaryRoundTripAndLocalUpdateRefreshesAll() throws Exception {
    List<InboxCache.Item> items = sample();
    items.get(0).modified = 1766320223000L;
    items.get(0).summary = "샘플식당 예약 확인 통화";
    List<InboxCache.Item> back =
        InboxCache.decode(InboxCache.encode("me", items), "me");
    assertEquals(1766320223000L, back.get(0).modified);
    assertEquals("샘플식당 예약 확인 통화", back.get(0).summary);
    // Old cache files without the new fields still load.
    assertEquals("id-2", back.get(1).id);
    assertEquals(0, back.get(1).modified);

    File file = new File(tmp.getRoot(), "inbox_cache.json");
    assertTrue(InboxCache.save(file, "me", items));
    assertTrue(
        InboxCache.update(
            file, "me", "id-1", "d".repeat(64), 1766400000000L, "새 요약", "새 요약"));
    InboxCache.Item updated = InboxCache.load(file, "me").get(0);
    assertEquals("d".repeat(64), updated.version);
    assertEquals(1766400000000L, updated.modified);
    assertEquals("새 요약", updated.summary);
    assertEquals("새 요약", updated.preview);
    assertFalse(InboxCache.reuseSummary(updated, "d".repeat(64), 1766320223000L));
  }
}

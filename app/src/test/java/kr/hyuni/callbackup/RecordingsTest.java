package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.io.FileOutputStream;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class RecordingsTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  static long at(int y, int mo, int d, int h, int mi, int s) {
    Calendar c = Calendar.getInstance();
    c.clear();
    c.set(y, mo - 1, d, h, mi, s);
    return c.getTimeInMillis();
  }

  @Test
  public void emptyFolderFallsBackToTimestampName() {
    long t = at(2026, 12, 23, 15, 30, 22);
    assertEquals("20261223_153022.m4a", Recordings.nameFor(new ArrayList<>(), t));
  }

  @Test
  public void followsExistingUnderscoreTimestampPattern() {
    long t = at(2026, 12, 23, 15, 30, 22);
    List<String> names =
        Arrays.asList("20261220_101010.m4a", "20261221_111111.m4a", "Voice 001.m4a", "notes.txt");
    assertEquals("20261223_153022.m4a", Recordings.nameFor(names, t));
    // 같은 이름이 이미 있으면 번호를 붙여 겹치지 않게 한다.
    names = Arrays.asList("20261223_153022.m4a", "20261220_101010.m4a");
    assertEquals("20261223_153022_1.m4a", Recordings.nameFor(names, t));
  }

  @Test
  public void followsExistingNumberedPrefixPattern() {
    long t = at(2026, 12, 23, 15, 30, 22);
    assertEquals(
        "Voice 003.m4a", Recordings.nameFor(Arrays.asList("Voice 001.m4a", "Voice 002.m4a"), t));
    assertEquals("음성 008.m4a", Recordings.nameFor(Arrays.asList("음성 007.m4a"), t));
    assertEquals(
        "Voice 010.m4a", Recordings.nameFor(Arrays.asList("Voice 008.m4a", "Voice 009.m4a"), t));
  }

  @Test
  public void followsExistingSeparatedDatePattern() {
    long t = at(2026, 12, 23, 15, 30, 22);
    assertEquals(
        "2026-12-23 15-30-22.m4a",
        Recordings.nameFor(Arrays.asList("2026-12-20 10-10-10.m4a", "2026-12-21 11-11-11.m4a"), t));
  }

  @Test
  public void whenLabelReadsTodayYesterdayAndDate() {
    Calendar now = Calendar.getInstance();
    now.clear();
    now.set(2026, 11, 23, 16, 0, 0);
    long nowMs = now.getTimeInMillis();
    assertEquals("오늘 15:30", Recordings.whenLabel(at(2026, 12, 23, 15, 30, 22), nowMs));
    assertEquals("어제", Recordings.whenLabel(at(2026, 12, 22, 9, 0, 0), nowMs));
    assertEquals("12/20", Recordings.whenLabel(at(2026, 12, 20, 9, 0, 0), nowMs));
    assertEquals("2025.12.20", Recordings.whenLabel(at(2025, 12, 20, 9, 0, 0), nowMs));
    assertEquals("", Recordings.whenLabel(0, nowMs));
  }

  @Test
  public void titleUsesMonthAndDay() {
    assertEquals("12/23 현장 녹음", Recordings.titleFor(at(2026, 12, 23, 15, 30, 22)));
  }

  @Test
  public void normalizeTitleTrimsCollapsesAndLimits() {
    assertEquals("거래처 미팅", Recordings.normalizeTitle("   거래처\n  미팅  "));
    assertEquals("", Recordings.normalizeTitle(null));
    assertEquals("", Recordings.normalizeTitle("   "));
    StringBuilder longText = new StringBuilder();
    for (int i = 0; i < 60; i++) longText.append('가');
    String t = Recordings.normalizeTitle(longText.toString());
    assertEquals(Recordings.TITLE_MAX, t.length());
    assertEquals("민수", Recordings.normalizeTitle("민수\t"));
  }

  @Test
  public void audioFileNameFilterAcceptsOnlyAudioExtensions() {
    assertTrue(Recordings.isAudioFileName("20261223_153022.m4a"));
    assertTrue(Recordings.isAudioFileName("Voice 001.MP3"));
    assertTrue(Recordings.isAudioFileName("rec.wav"));
    assertTrue(Recordings.isAudioFileName("x.amr"));
    assertTrue(Recordings.isAudioFileName("x.3gp"));
    assertTrue(Recordings.isAudioFileName("x.aac"));
    assertTrue(Recordings.isAudioFileName("x.ogg"));
    assertFalse(Recordings.isAudioFileName("notes.txt"));
    assertFalse(Recordings.isAudioFileName("photo.jpg"));
    assertFalse(Recordings.isAudioFileName("audio.m4a.bak"));
    assertFalse(Recordings.isAudioFileName("m4a"));
    assertFalse(Recordings.isAudioFileName(".m4a"));
    assertFalse(Recordings.isAudioFileName(null));
    assertFalse(Recordings.isAudioFileName(""));
  }

  @Test
  public void excludedDirNamesSkipCallAndHiddenFolders() {
    assertTrue(Recordings.isExcludedDirName("Call"));
    assertTrue(Recordings.isExcludedDirName("calls"));
    assertTrue(Recordings.isExcludedDirName(" Call Recording "));
    assertTrue(Recordings.isExcludedDirName("call recordings"));
    assertTrue(Recordings.isExcludedDirName("call_recording"));
    assertTrue(Recordings.isExcludedDirName("Call-Recordings"));
    assertTrue(Recordings.isExcludedDirName("통화"));
    assertTrue(Recordings.isExcludedDirName("통화녹음"));
    assertTrue(Recordings.isExcludedDirName(" 통화 녹음 "));
    assertTrue(Recordings.isExcludedDirName("내 통화기록"));
    assertTrue(Recordings.isExcludedDirName(".hidden"));
    assertTrue(Recordings.isExcludedDirName(".Voice Recorder"));
    assertTrue(Recordings.isExcludedDirName(null));
    assertTrue(Recordings.isExcludedDirName("   "));
    assertFalse(Recordings.isExcludedDirName("Voice Recorder"));
    assertFalse(Recordings.isExcludedDirName("음성 녹음"));
    assertFalse(Recordings.isExcludedDirName("Recordings"));
    assertFalse(Recordings.isExcludedDirName("Samsung"));
    assertFalse(Recordings.isExcludedDirName("Calligraphy"));
    assertFalse(Recordings.isExcludedDirName("Calltalk"));
  }

  @Test
  public void importedTitleUsesFileStemUpToLimit() {
    assertEquals("우리나라의 가을하늘 2", Recordings.importedTitle("우리나라의 가을하늘 2.m4a"));
    assertEquals("음성 032", Recordings.importedTitle("음성 032.mp3"));
    assertEquals("", Recordings.importedTitle(null));
    assertEquals("", Recordings.importedTitle(""));
    StringBuilder longText = new StringBuilder();
    for (int i = 0; i < 60; i++) longText.append('가');
    String t = Recordings.importedTitle(longText + ".m4a");
    assertEquals(Recordings.TITLE_MAX, t.length());
  }

  static File touch(File f) throws Exception {
    File p = f.getParentFile();
    if (p != null) assertTrue(p.isDirectory() || p.mkdirs());
    try (FileOutputStream out = new FileOutputStream(f)) {
      out.write(new byte[] {1});
    }
    return f;
  }

  @Test
  public void collectAudioFilesScansSubfoldersWithinDepthAndSkipsExcluded() throws Exception {
    File root = tmp.newFolder("Recordings");
    File top = touch(new File(root, "top.m4a"));
    File voice = new File(root, "Voice Recorder");
    touch(new File(voice, "우리나라의 가을하늘 2.m4a"));
    touch(new File(voice, "음성 032.mp3"));
    touch(new File(new File(voice, "deep"), "a.wav"));
    touch(new File(new File(new File(voice, "deep"), "deeper"), "b.m4a"));
    touch(new File(new File(new File(new File(voice, "deep"), "deeper"), "tooDeep"), "c.m4a"));
    touch(new File(new File(root, "Call Recordings"), "call1.m4a"));
    touch(new File(new File(root, "통화 녹음"), "call2.m4a"));
    touch(new File(new File(root, ".hidden"), "h.m4a"));
    touch(new File(root, "notes.txt"));
    File empty = new File(root, "empty.m4a");
    assertTrue(empty.createNewFile()); // 0바이트 파일은 건너뛴다

    List<File> out = new ArrayList<>();
    Set<String> known = new HashSet<>();
    known.add(Recordings.canonicalPath(top.getAbsolutePath())); // 이미 색인된 파일은 제외
    Set<String> seen = new HashSet<>();
    Recordings.collectAudioFiles(root, Recordings.SCAN_MAX_DEPTH, known, seen, out);

    Set<String> names = new HashSet<>();
    for (File f : out) names.add(f.getName());
    assertEquals(
        new HashSet<>(Arrays.asList("우리나라의 가을하늘 2.m4a", "음성 032.mp3", "a.wav", "b.m4a")), names);
    assertEquals(4, out.size());
    // 깊이 4(tooDeep) · 제외 폴더 · 숨김 폴더 · 0바이트 · 비오디오 · 이미 색인된 파일은 제외.
    assertFalse(names.contains("top.m4a"));
    assertFalse(names.contains("c.m4a"));
    assertFalse(names.contains("call1.m4a"));
    assertFalse(names.contains("call2.m4a"));
    assertFalse(names.contains("h.m4a"));
    assertFalse(names.contains("notes.txt"));
    assertFalse(names.contains("empty.m4a"));

    // 같은 트리를 다시 훑으면 seen 덕분에 중복이 늘지 않는다.
    Recordings.collectAudioFiles(root, Recordings.SCAN_MAX_DEPTH, known, seen, out);
    assertEquals(4, out.size());

    // 깊이 0이면 최상위 파일만.
    List<File> shallow = new ArrayList<>();
    Recordings.collectAudioFiles(root, 0, new HashSet<>(), new HashSet<>(), shallow);
    assertEquals(1, shallow.size());
    assertEquals("top.m4a", shallow.get(0).getName());
  }

  @Test
  public void planRemovalKeepsOthersAndSkipsProtectedActiveFile() {
    String json =
        "{\"items\":["
            + "{\"id\":\"local:a\",\"path\":\"/storage/Recordings/a.m4a\",\"startedAt\":1},"
            + "{\"id\":\"local:b\",\"path\":\"/storage/Recordings/b.m4a\",\"startedAt\":2},"
            + "{\"id\":\"local:c\",\"path\":\"/storage/Recordings/c.m4a\",\"startedAt\":3}"
            + "]}";
    Set<String> ids = new LinkedHashSet<>(Arrays.asList("local:a", "local:b", "local:missing"));
    Recordings.Removal plan = Recordings.planRemoval(json, ids, new HashSet<>());
    assertEquals(new LinkedHashSet<>(Arrays.asList("local:a", "local:b")), plan.removedIds);
    assertEquals(Arrays.asList("/storage/Recordings/a.m4a", "/storage/Recordings/b.m4a"), plan.paths);
    assertEquals(1, plan.kept.size());
    assertEquals("local:c", plan.kept.get(0).optString("id"));

    // 지금 녹음 중인 파일(보호 경로)은 지우지 않고 색인에 남긴다.
    Set<String> protect = new HashSet<>(Collections.singletonList("/storage/Recordings/b.m4a"));
    Recordings.Removal guarded = Recordings.planRemoval(json, ids, protect);
    assertEquals(Collections.singleton("local:a"), guarded.removedIds);
    assertEquals(2, guarded.kept.size());

    // 없는 id·고장난 JSON은 아무것도 지우지 않는다.
    assertEquals(0, Recordings.planRemoval(json, Collections.singleton("local:zz"), null).removedIds.size());
    assertEquals(0, Recordings.planRemoval("not json", ids, null).removedIds.size());
    assertEquals(0, Recordings.planRemoval(json, Collections.emptySet(), null).removedIds.size());
  }

  @Test
  public void vaultScanExcludesRecordedIndexPaths() throws Exception {
    // 같은 Recordings 폴더에 있어도 색인(현장 녹음)에 등록된 경로는 통화녹음 스캔에서 뺀다.
    File recorded = new File(tmp.getRoot(), "Recordings/20261223_153022.m4a");
    assertTrue(recorded.getParentFile().mkdirs());
    assertTrue(recorded.createNewFile());
    File call = new File(tmp.getRoot(), "Recordings/Call/20261223_170000.m4a");
    assertTrue(call.getParentFile().mkdirs());
    assertTrue(call.createNewFile());
    Set<String> indexed = new HashSet<>();
    indexed.add(recorded.getCanonicalPath());
    List<File> out = Recordings.withoutRecorded(Arrays.asList(recorded, call), indexed);
    assertEquals(1, out.size());
    assertEquals("20261223_170000.m4a", out.get(0).getName());
    // 색인이 비어 있으면 그대로 둔다.
    assertEquals(2, Recordings.withoutRecorded(Arrays.asList(recorded, call), Collections.emptySet()).size());
  }

  @Test
  public void recordedEntryNameMatchesIndexedFileName() {
    Set<String> names = new HashSet<>();
    names.add("20261223_153022.m4a");
    // 이미 백업된 옛 현장 녹음(.m4a.txt)은 통화 탭에서 숨긴다.
    assertTrue(Recordings.isRecordedEntry("20261223_153022.m4a.txt", names));
    assertTrue(Recordings.isRecordedEntry("20261223_153022.m4a", names));
    assertFalse(Recordings.isRecordedEntry("20261223_170000.m4a.txt", names));
    assertFalse(Recordings.isRecordedEntry(null, names));
  }
}

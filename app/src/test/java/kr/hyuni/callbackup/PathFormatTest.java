package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class PathFormatTest {
  @Test
  public void internalStorageBecomesFriendlyTrail() {
    assertEquals(
        "내 파일 › Recordings › Call",
        PathFormat.friendly("/storage/emulated/0/Recordings/Call"));
    assertEquals("내 파일 › Recordings", PathFormat.friendly("/storage/emulated/0/Recordings/"));
    assertEquals("내 파일 › Call", PathFormat.friendly("/sdcard/Call"));
    assertEquals("내 파일", PathFormat.friendly("/storage/emulated/0"));
  }

  @Test
  public void removableCardKeepsCardName() {
    assertEquals(
        "내 파일 › ABCD-1234 › Recordings › Call",
        PathFormat.friendly("/storage/ABCD-1234/Recordings/Call"));
  }

  @Test
  public void missingFolderIsCollapsedToOneLine() {
    assertEquals(
        "내 파일 › Call (없음)", PathFormat.friendly("/storage/emulated/0/Call", false));
    assertEquals(
        "내 파일 › Call", PathFormat.friendly("/storage/emulated/0/Call", true));
    assertEquals("", PathFormat.friendly(null));
    assertEquals("", PathFormat.friendly("   "));
  }

  @Test
  public void folderStateLabels() {
    assertEquals("접근 가능", PathFormat.folderState(true, true));
    assertEquals("권한 확인", PathFormat.folderState(true, false));
    assertEquals("폴더 없음", PathFormat.folderState(false, false));
  }
}

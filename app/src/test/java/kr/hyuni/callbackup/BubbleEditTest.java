package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.IOException;
import org.junit.Test;

public class BubbleEditTest {
  static final String ORIGINAL = "\ufeff[00:01] 상대: 안녕\r\n\r\n[00:06] 나: 안녕\r\n";

  BubbleEdit selected() {
    return new BubbleEdit(new Transcript(ORIGINAL), 1);
  }

  @Test
  public void initialDraft() {
    BubbleEdit e = selected();
    assertEquals("안녕", e.text);
    assertEquals("나", e.speaker());
    assertFalse(e.dirty());
    assertFalse(e.valid());
  }

  @Test
  public void onlySelectedOccurrenceChanges() {
    BubbleEdit e = selected();
    e.text = "수정한 문장";
    assertEquals(ORIGINAL.replace("나: 안녕", "나: 수정한 문장"), e.next());
    assertEquals(ORIGINAL, e.source.raw);
  }

  @Test
  public void toggleSpeakerAndCancel() {
    BubbleEdit e = selected();
    e.swapped = true;
    assertTrue(e.valid());
    assertEquals("상대", e.speaker());
    assertEquals(ORIGINAL.replace("나:", "상대:"), e.next());
    e.swapped = false;
    assertFalse(e.dirty());
    assertEquals(ORIGINAL, e.source.raw);
  }

  @Test
  public void plainLineAndPaste() {
    BubbleEdit e = new BubbleEdit(new Transcript("첫 줄\n둘째 줄"), 0);
    e.swapped = true;
    e.text = "여러\r\n줄";
    assertEquals("나: 여러 줄\n둘째 줄", e.next());
  }

  @Test
  public void rejectEmpty() {
    BubbleEdit e = selected();
    e.text = "  \n";
    assertFalse(e.valid());
    assertThrows(IllegalStateException.class, e::next);
  }

  @Test
  public void safeRetry() throws Exception {
    BubbleEdit e = selected();
    e.text = "응";
    assertTrue(BubbleEdit.needsWrite(ORIGINAL, e.next(), ORIGINAL));
    assertFalse(BubbleEdit.needsWrite(ORIGINAL, e.next(), e.next()));
    assertThrows(IOException.class, () -> BubbleEdit.needsWrite(ORIGINAL, e.next(), "다른 수정"));
    assertEquals("응", e.text);
  }

  @Test
  public void locateFindsSameLineAfterDocumentChanged() {
    BubbleEdit e = selected();
    // 편집 도중 다른 대사가 추가돼 위치가 밀린 문서
    String changed = "[00:01] 상대: 안녕\n[00:03] 상대: 새 대사\n[00:06] 나: 안녕\n";
    int at = BubbleEdit.locate(new Transcript(changed), e);
    assertEquals(2, at);
    BubbleEdit rebased = new BubbleEdit(new Transcript(changed), at);
    rebased.text = "수정";
    assertEquals(changed.replace("나: 안녕", "나: 수정"), rebased.next());
    // 같은 대사가 둘이면 어느 것인지 알 수 없어 -1
    String dup = "[00:01] 상대: 안녕\n[00:02] 나: 안녕\n[00:09] 나: 안녕\n";
    assertEquals(-1, BubbleEdit.locate(new Transcript(dup), e));
    assertEquals(-1, BubbleEdit.locate(null, e));
  }

}

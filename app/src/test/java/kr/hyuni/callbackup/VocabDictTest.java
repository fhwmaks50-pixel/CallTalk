package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class VocabDictTest {
  @Test
  public void parseTrimsDropsEmptyAndDedupes() {
    List<String> words = VocabDict.parse(" 갈비, ,샘플식당 , 갈비,사장님 ,");
    assertEquals(Arrays.asList("갈비", "샘플식당", "사장님"), words);
    // full-width commas and new lines also split; English dedupes case-insensitively.
    assertEquals(Arrays.asList("Toss", "삼겹살"), VocabDict.parse("Toss，toss\n삼겹살"));
    assertTrue(VocabDict.parse(null).isEmpty());
    assertTrue(VocabDict.parse("  , ,  ").isEmpty());
  }

  @Test
  public void cleanAndJoinRoundTrip() {
    assertEquals("갈비, 사장님", VocabDict.clean(" 갈비 ,, 갈비 , 사장님 "));
    assertEquals("", VocabDict.clean(""));
    assertEquals("갈비, 사장님", VocabDict.join(Arrays.asList("갈비", " 사장님 ", "갈비")));
    assertEquals("", VocabDict.join(null));
  }

  @Test
  public void hintCarriesPartnerNameAndWords() {
    String hint = VocabDict.hint("갈비, 사장님", "통화 사장님");
    assertTrue(hint.contains("사장님"));
    assertTrue(hint.contains("갈비, 사장님"));
    assertTrue(hint.contains("상대방 이름"));
    assertTrue(hint.contains("자주 쓰는 단어"));
    // Unknown partner placeholder is skipped.
    String onlyWords = VocabDict.hint("갈비", "알 수 없는 상대");
    assertFalse(onlyWords.contains("알 수 없는"));
    assertTrue(onlyWords.contains("갈비"));
    // Empty dictionary and unknown partner -> empty hint.
    assertEquals("", VocabDict.hint("", "알 수 없는 상대"));
    assertEquals("", VocabDict.hint(null, null));
  }
}

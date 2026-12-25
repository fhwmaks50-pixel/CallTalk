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

  @Test
  public void hasChecksCaseInsensitivelyAndIgnoresSpacing() {
    assertTrue(VocabDict.has("갈비, Toss", "toss"));
    assertTrue(VocabDict.has("갈비, 샘플 식당", "  샘플   식당 "));
    assertFalse(VocabDict.has("갈비", "사장님"));
    assertFalse(VocabDict.has("", "갈비"));
    assertFalse(VocabDict.has("갈비", "  "));
    assertFalse(VocabDict.has("갈비", null));
  }

  @Test
  public void canAddOnlyAcceptsANewSingleWordWithinLimits() {
    assertTrue(VocabDict.canAdd("", "샘플동"));
    assertTrue(VocabDict.canAdd("갈비, 사장님", "샘플동"));
    // 대소문자 무시 중복·빈칸·쉼표·길이 초과는 등록할 수 없다.
    assertFalse(VocabDict.canAdd("Toss", "toss"));
    assertFalse(VocabDict.canAdd("갈비", "  "));
    assertFalse(VocabDict.canAdd("갈비", null));
    assertFalse(VocabDict.canAdd("갈비", "샘플동, 사장님"));
    assertFalse(VocabDict.canAdd("갈비", "가산" + String.join("", Collections.nCopies(VocabDict.MAX_LEN, "나"))));
    assertTrue(VocabDict.canAdd("갈비", String.join("", Collections.nCopies(VocabDict.MAX_LEN, "나"))));
    // 이미 MAX_WORDS개가 가득 차면 더 넣지 않는다.
    StringBuilder full = new StringBuilder();
    for (int i = 0; i < VocabDict.MAX_WORDS; i++) full.append("단어").append(i).append(',');
    assertEquals(VocabDict.MAX_WORDS, VocabDict.parse(full.toString()).size());
    assertFalse(VocabDict.canAdd(full.toString(), "새단어"));
  }

  @Test
  public void addWordAppendsAndKeepsOriginalWhenItCannot() {
    assertEquals("갈비, 사장님, 샘플동", VocabDict.addWord("갈비, 사장님", " 샘플동 "));
    assertEquals("갈비, 사장님", VocabDict.addWord("갈비, 사장님", "사장님"));
    assertEquals("갈비, 사장님", VocabDict.addWord("갈비, 사장님", ""));
    assertEquals(
        "갈비, 사장님",
        VocabDict.addWord(
            "갈비, 사장님", "가" + String.join("", Collections.nCopies(VocabDict.MAX_LEN, "나"))));
    // 저장 문자열은 다시 parse()해도 같은 단어 목록이다.
    List<String> round = VocabDict.parse(VocabDict.addWord("Toss, 갈비", "사장님"));
    assertEquals(Arrays.asList("Toss", "갈비", "사장님"), round);
    assertEquals("", VocabDict.addWord("", ""));
  }
}

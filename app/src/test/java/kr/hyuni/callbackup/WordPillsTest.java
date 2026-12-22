package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class WordPillsTest {
  @Test
  public void parsesLegacyCommaStringWithSpacesAndEmptyTokens() {
    List<String> words = WordPills.parse(" 갈비, , 샘플 소갈비 ,  , 김 대표님 , 갈비 ,");
    assertEquals(Arrays.asList("갈비", "샘플 소갈비", "김 대표님"), words);
    // Full-width commas and line breaks split; English dedupes case-insensitively.
    assertEquals(Arrays.asList("Toss", "삼겹살"), WordPills.parse("Toss，toss\n삼겹살"));
    assertTrue(WordPills.parse(null).isEmpty());
    assertTrue(WordPills.parse("   , ,  ").isEmpty());
  }

  @Test
  public void keepsSpacesInsidePhrases() {
    List<String> words = WordPills.parse("김 대표님, 샘플 소갈비, 서울 강남점");
    assertEquals(Arrays.asList("김 대표님", "샘플 소갈비", "서울 강남점"), words);
    // Adding a multi-word phrase through the chat input must keep the space, not split it.
    List<String> added = WordPills.add(new ArrayList<>(), "김 대표님");
    assertEquals(Collections.singletonList("김 대표님"), added);
    assertEquals(Collections.singletonList("샘플 소갈비"), WordPills.add(new ArrayList<>(), "  샘플   소갈비  "));
    // Single input with spaces only is blank.
    assertTrue(WordPills.add(Collections.singletonList("갈비"), "    ").size() == 1);
    assertTrue(WordPills.splitInput("  ").isEmpty());
  }

  @Test
  public void commaPasteAddsSeveralAtOnce() {
    List<String> before = new ArrayList<>(Arrays.asList("갈비", "김 대표님"));
    List<String> after = WordPills.add(before, "직원A, 홍길동");
    assertEquals(Arrays.asList("갈비", "김 대표님", "직원A", "홍길동"), after);
    // Original list is not mutated (pure helper).
    assertEquals(Arrays.asList("갈비", "김 대표님"), before);

    List<String> pasted = WordPills.add(new ArrayList<>(), "갈비, 직원A,홍길동，사장님");
    assertEquals(Arrays.asList("갈비", "직원A", "홍길동", "사장님"), pasted);
  }

  @Test
  public void preventsDuplicatesAndIgnoresBlankEntries() {
    List<String> base = Arrays.asList("Toss", "갈비", "김 대표님");
    assertEquals(base, WordPills.add(base, "toss"));
    assertEquals(base, WordPills.add(base, " TOSS , 갈비 , "));
    assertEquals(base, WordPills.add(base, "   "));
    assertEquals(base, WordPills.add(base, ", ,"));
    assertEquals(base, WordPills.add(base, null));
    // Duplicate mixed with a new word: only the new one is added.
    assertEquals(
        Arrays.asList("Toss", "갈비", "김 대표님", "직원A"),
        WordPills.add(base, "갈비, 직원A, toss"));
    assertTrue(WordPills.contains(base, " toss "));
    assertFalse(WordPills.contains(base, "없는단어"));
  }

  @Test
  public void removesMiddlePillAndKeepsOrder() {
    List<String> base = Arrays.asList("갈비", "사장님", "김 대표님", "직원A");
    assertEquals(Arrays.asList("갈비", "김 대표님", "직원A"), WordPills.remove(base, 1));
    assertEquals(Arrays.asList("사장님", "김 대표님", "직원A"), WordPills.remove(base, 0));
    assertEquals(Arrays.asList("갈비", "사장님", "김 대표님"), WordPills.remove(base, 3));
    // Out-of-range removal leaves the list intact; null is safe; original untouched.
    assertEquals(base, WordPills.remove(base, -1));
    assertEquals(base, WordPills.remove(base, 9));
    assertTrue(WordPills.remove(null, 0).isEmpty());
    assertEquals(4, base.size());

    // Add then remove the freshly added pill -> back to the original order.
    List<String> added = WordPills.add(base, "샘플 소갈비");
    assertEquals(Arrays.asList("갈비", "사장님", "김 대표님", "직원A"),
        WordPills.remove(added, added.indexOf("샘플 소갈비")));
  }

  @Test
  public void formatsBackToCommaSeparatedStringAndEmptyState() {
    List<String> words = Arrays.asList("갈비", " 김 대표님 ", "샘플 소갈비", "갈비");
    assertEquals("갈비, 김 대표님, 샘플 소갈비", WordPills.format(words));
    assertEquals("", WordPills.format(new ArrayList<>()));
    assertEquals("", WordPills.format(null));
    // Round-trip: parse(format(list)) == list.
    List<String> saved = WordPills.add(new ArrayList<>(), "사장님, 직원A, 김 대표님");
    assertEquals(saved, WordPills.parse(WordPills.format(saved)));
    assertEquals("사장님, 직원A, 김 대표님", WordPills.format(saved));
  }

  @Test
  public void addRespectsVocabLengthAndCountLimits() {
    StringBuilder longWord = new StringBuilder();
    for (int i = 0; i < 60; i++) longWord.append('가');
    List<String> added = WordPills.add(new ArrayList<>(), longWord.toString());
    assertEquals(1, added.size());
    assertEquals(VocabDict.MAX_LEN, added.get(0).length());

    List<String> many = new ArrayList<>();
    for (int i = 0; i < VocabDict.MAX_WORDS + 5; i++) many.add("단어" + i);
    String csv = WordPills.format(many);
    assertEquals(VocabDict.MAX_WORDS, WordPills.parse(csv).size());
    List<String> full = WordPills.add(new ArrayList<>(WordPills.parse(csv)), "새단어");
    assertEquals(VocabDict.MAX_WORDS, full.size());
  }

  @Test
  public void packRowsFillsFirstFloorThenStacksAbove() {
    // 1층(width 60+gap10+60=130)이 가득 차면 다음 알약은 2층(위)으로 올라간다.
    List<List<Integer>> rows = WordPills.packRows(new int[] {60, 60, 90}, 10, 140);
    assertEquals(2, rows.size());
    assertEquals(Arrays.asList(0, 1), rows.get(0));
    assertEquals(Collections.singletonList(2), rows.get(1));

    // Exact fit stays on the same row; one pixel more wraps to the next floor.
    assertEquals(1, WordPills.packRows(new int[] {60, 60}, 10, 130).size());
    assertEquals(2, WordPills.packRows(new int[] {60, 61}, 10, 130).size());

    // Many pills: row 0 (bottom) fills first, then row 1, then row 2 above.
    List<List<Integer>> floors = WordPills.packRows(new int[] {40, 40, 40, 40, 40, 40, 40}, 10, 100);
    assertEquals(4, floors.size());
    assertEquals(Arrays.asList(0, 1), floors.get(0));
    assertEquals(Arrays.asList(2, 3), floors.get(1));
    assertEquals(Arrays.asList(4, 5), floors.get(2));
    assertEquals(Collections.singletonList(6), floors.get(3));

    // Edge cases: empty input, single pill wider than the row, zero width.
    assertTrue(WordPills.packRows(new int[] {}, 10, 100).isEmpty());
    assertTrue(WordPills.packRows(null, 10, 100).isEmpty());
    List<List<Integer>> over = WordPills.packRows(new int[] {300, 40}, 10, 100);
    assertEquals(2, over.size());
    assertEquals(Collections.singletonList(0), over.get(0));
    assertEquals(Collections.singletonList(1), over.get(1));
    assertEquals(2, WordPills.packRows(new int[] {0, 100}, 10, 100).size());
  }
}

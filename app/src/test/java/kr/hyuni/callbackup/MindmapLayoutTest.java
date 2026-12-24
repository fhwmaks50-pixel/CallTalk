package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class MindmapLayoutTest {
  // 한글 글자 하나를 글자 크기와 같은 폭으로 보는 가짜 측정기.
  static final MindmapLayout.Measure MEASURE = (text, px) -> text == null ? 0 : text.length() * px;

  static MindmapLayout.Spec spec() {
    return new MindmapLayout.Spec(
        20, // rootPx
        16, // branchPx
        12, // minBranchPx
        12, // rootPadX
        8, // rootPadY
        10, // branchPadX
        6, // branchPadY
        24, // rootLineHeight
        20, // branchLineHeight
        36, // minRootHeight
        28, // minBranchHeight
        12, // rootGap
        8, // sideMargin
        10, // topMargin
        12, // bottomMargin
        16, // rowGap
        120, // rootMaxTextWidth
        160, // branchMaxTextWidth
        2); // maxBranchLines
  }

  static String compact(String s) {
    return s == null ? "" : s.replaceAll("\\s+", "");
  }

  @Test
  public void branchTextIsNeverTruncatedAndFitsInsideItsPill() {
    List<String> branches =
        Arrays.asList(
            "방값 부담과 지원 이야기", // 13자
            "연휴 일정 조정",
            "김장 도와드리기",
            "임플란트 일정과 비용",
            "건강 검진 결과 함께 보기",
            "아주 긴 가지 문구도 글자를 하나도 자르지 않고 모두 보여 주어야 합니다");
    MindmapLayout.Result r =
        MindmapLayout.compute("가족 통화 요약", branches, spec(), MEASURE);
    assertEquals(branches.size(), r.nodes.size());
    for (int i = 0; i < branches.size(); i++) {
      MindmapLayout.Node n = r.nodes.get(i);
      assertEquals(compact(branches.get(i)), compact(n.joined()));
      for (String line : n.lines) {
        assertFalse(line.contains("…"));
        assertFalse(line.contains("..."));
        assertTrue(MEASURE.width(line, n.textPx) <= 160f + 0.01f);
      }
      // 알약 폭이 가장 긴 줄 + 좌우 여백 이상이어야 글자가 들어간다.
      float maxLine = 0;
      for (String line : n.lines) maxLine = Math.max(maxLine, MEASURE.width(line, n.textPx));
      assertTrue(n.w >= maxLine + 20f - 0.01f);
      // 알약 높이도 줄 수만큼 커진다.
      assertTrue(n.h >= n.lines.size() * 20f + 12f - 0.01f);
    }
  }

  @Test
  public void normalBranchesWrapToAtMostTwoLinesWithFontShrink() {
    // 13자: 16px에서 한 줄 10자 → 2줄이면 들어간다.
    MindmapLayout.Result a =
        MindmapLayout.compute(
            "주제", Collections.singletonList("방값 부담과 지원 이야기"), spec(), MEASURE);
    assertTrue(a.nodes.get(0).lines.size() <= 2);
    assertEquals(16f, a.nodes.get(0).textPx, 0.01f);

    // 22자: 16px·15px에서는 3줄, 14px에서 11자씩 2줄로 들어가도록 글자를 줄인다.
    String text22 = "가나다라마바사아자차카타파하가나다라마바사아";
    assertEquals(22, text22.length());
    MindmapLayout.Result b =
        MindmapLayout.compute("주제", Collections.singletonList(text22), spec(), MEASURE);
    assertEquals(2, b.nodes.get(0).lines.size());
    assertEquals(14f, b.nodes.get(0).textPx, 0.01f);
    assertEquals(compact(text22), compact(b.nodes.get(0).joined()));
  }

  @Test
  public void longBranchKeepsAllLinesInsteadOfCuttingText() {
    String longText = "가나다라마바사아자차카타파하가나다라마바사아자차카타파하";
    MindmapLayout.Result r =
        MindmapLayout.compute("주제", Collections.singletonList(longText), spec(), MEASURE);
    MindmapLayout.Node n = r.nodes.get(0);
    assertEquals(compact(longText), compact(n.joined()));
    assertTrue(n.lines.size() > 2);
    assertEquals(12f, n.textPx, 0.01f); // 최소 글자 크기까지 줄여 최대한 담는다
    // 그래도 넘치면 알약 높이가 줄 수만큼 늘어난다.
    assertTrue(n.h >= n.lines.size() * 20f + 12f - 0.01f);
  }

  @Test
  public void rootWrapsWithinCapAndNodesStayInsideCanvas() {
    String root = "가족와의 아주 긴 통화 요약 주제 문장";
    List<String> branches =
        Arrays.asList("방값 이야기", "연휴 일정", "김장", "임플란트 비용", "건강 검진");
    MindmapLayout.Result r = MindmapLayout.compute(root, branches, spec(), MEASURE);
    assertEquals(compact(root), compact(String.join("", r.root.lines)));
    for (String line : r.root.lines) {
      assertTrue(MEASURE.width(line, r.root.textPx) <= 120f + 0.01f);
    }
    assertTrue(r.root.w <= 120f + 24f + 0.01f);
    assertTrue(r.root.x >= 0 && r.root.x + r.root.w <= r.width + 0.01f);
    assertTrue(r.root.y >= 0 && r.root.y + r.root.h <= r.height + 0.01f);

    float rootCenterX = r.root.x + r.root.w / 2f;
    for (MindmapLayout.Node n : r.nodes) {
      assertTrue(n.x >= 0f - 0.01f);
      assertTrue(n.x + n.w <= r.width + 0.01f);
      assertTrue(n.y >= 0f - 0.01f);
      assertTrue(n.y + n.h <= r.height + 0.01f);
      boolean leftSide = n.x + n.w <= r.root.x + 0.01f;
      boolean rightSide = n.x >= r.root.x + r.root.w - 0.01f;
      assertTrue("왼쪽 또는 오른쪽에 있어야 한다", leftSide || rightSide);
      if (leftSide) assertTrue(n.x + n.w <= r.root.x - 12f + 0.01f);
      if (rightSide) assertTrue(n.x >= r.root.x + r.root.w + 12f - 0.01f);
    }
    // 같은 쪽 가지들은 서로 겹치지 않는다.
    List<MindmapLayout.Node> left = new ArrayList<>(), right = new ArrayList<>();
    for (MindmapLayout.Node n : r.nodes) {
      if (n.x + n.w <= rootCenterX) left.add(n);
      else right.add(n);
    }
    for (List<MindmapLayout.Node> side : Arrays.asList(left, right)) {
      side.sort(Comparator.comparingDouble(n -> n.y));
      for (int i = 1; i < side.size(); i++) {
        MindmapLayout.Node prev = side.get(i - 1), cur = side.get(i);
        assertTrue(prev.y + prev.h <= cur.y + 0.01f);
      }
    }
  }

  @Test
  public void heightGrowsWhenBranchesWrapToMoreLines() {
    MindmapLayout.Result shortOne =
        MindmapLayout.compute("주제", Collections.singletonList("김장"), spec(), MEASURE);
    MindmapLayout.Result longOne =
        MindmapLayout.compute(
            "주제",
            Collections.singletonList("가나다라마바사아자차카타파하가나다라마바사아자차카타파하"),
            spec(),
            MEASURE);
    assertTrue(longOne.nodes.get(0).h > shortOne.nodes.get(0).h);
    assertTrue(longOne.height > shortOne.height);
  }

  @Test
  public void rootWrapsAtWordBoundariesInsteadOfMidWord() {
    // v1.2.1: '방값 지원과 일상 대화'가 '방값 지원과 일상 대' / '화'로 단어 중간에서 끊기지 않는다.
    MindmapLayout.Result r =
        MindmapLayout.compute(
            "방값 지원과 일상 대화", Collections.singletonList("김장"), spec(), MEASURE);
    assertEquals(Arrays.asList("방값 지원과", "일상 대화"), r.root.lines);
    assertEquals(compact("방값 지원과 일상 대화"), compact(String.join("", r.root.lines)));
    for (String line : r.root.lines) {
      assertTrue(MEASURE.width(line, r.root.textPx) <= 120f + 0.01f);
    }
  }

  @Test
  public void wrapPrefersWordBoundariesOverMidWordCuts() {
    // 6자 폭(120px)에서 '방값 지원과'(6자)는 한 줄에 맞고, '일상 대화'(5자)는 다음 줄로 통째로 내려간다.
    List<String> lines = MindmapLayout.wrap("방값 지원과 일상 대화", 120f, 20f, MEASURE);
    assertEquals(Arrays.asList("방값 지원과", "일상 대화"), lines);
    assertFalse(lines.contains("방값 지원과 일상 대"));
  }

  @Test
  public void wrapSplitsOnlyWhenSingleWordExceedsMaxWidth() {
    // 공백 없는 22자 어절은 글자 단위로 나눈다(한 줄 6자씩 6+6+6+4).
    String word = "가나다라마바사아자차카타파하가나다라마바사아";
    List<String> lines = MindmapLayout.wrap(word, 120f, 20f, MEASURE);
    assertEquals(4, lines.size());
    assertEquals(word, String.join("", lines));
    // 앞 어절은 통째로 남고, 넘치는 어절만 글자 단위로 나뉜다.
    List<String> mixed = MindmapLayout.wrap("방값 지원과 일상대화가길어요", 120f, 20f, MEASURE);
    assertEquals(Arrays.asList("방값 지원과", "일상대화가길", "어요"), mixed);
  }

  @Test
  public void nodeHitTestFindsBranchAndLeafHelpersWork() {
    MindmapLayout.Result r =
        MindmapLayout.compute("주제", Collections.singletonList("방값 이야기"), spec(), MEASURE);
    MindmapLayout.Node n = r.nodes.get(0);
    assertTrue(n.contains(n.x + 1, n.y + 1));
    assertFalse(n.contains(n.x - 5, n.y));
    assertTrue(r.root.h >= 36f);
    assertTrue(r.height >= 10f + 36f + 12f);
  }
}

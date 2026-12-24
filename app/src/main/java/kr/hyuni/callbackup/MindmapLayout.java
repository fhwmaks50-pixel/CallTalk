package kr.hyuni.callbackup;

import java.util.*;

// v1.2.0: 마인드맵 레이아웃 계산(순수 자바, 단위 테스트 대상).
// - 화면 폭에 억지로 맞추지 않고 '넉넉한 콘텐츠 캔버스'의 좌표를 만든다(화면에는 MindmapView 가
//   패닝·핀치 줌으로 보여 준다).
// - 가지 문구는 잘라내지 않고 온전한 텍스트 폭으로 배치한다(길면 최대 2줄 목표로 줄바꿈하고,
//   그래도 넘치면 글자 크기를 조금 줄여 다시 줄바꿈한다).
// - 줄 수가 늘어나면 알약 높이와 캔버스 높이도 함께 커진다.
final class MindmapLayout {
  interface Measure {
    float width(String text, float textPx);
  }

  static final class Spec {
    float rootPx, branchPx, minBranchPx;
    float rootPadX, rootPadY, branchPadX, branchPadY;
    float rootLineHeight, branchLineHeight;
    float minRootHeight, minBranchHeight;
    float rootGap, sideMargin, topMargin, bottomMargin, rowGap;
    float rootMaxTextWidth, branchMaxTextWidth;
    int maxBranchLines;

    Spec(
        float rootPx,
        float branchPx,
        float minBranchPx,
        float rootPadX,
        float rootPadY,
        float branchPadX,
        float branchPadY,
        float rootLineHeight,
        float branchLineHeight,
        float minRootHeight,
        float minBranchHeight,
        float rootGap,
        float sideMargin,
        float topMargin,
        float bottomMargin,
        float rowGap,
        float rootMaxTextWidth,
        float branchMaxTextWidth,
        int maxBranchLines) {
      this.rootPx = rootPx;
      this.branchPx = branchPx;
      this.minBranchPx = minBranchPx;
      this.rootPadX = rootPadX;
      this.rootPadY = rootPadY;
      this.branchPadX = branchPadX;
      this.branchPadY = branchPadY;
      this.rootLineHeight = rootLineHeight;
      this.branchLineHeight = branchLineHeight;
      this.minRootHeight = minRootHeight;
      this.minBranchHeight = minBranchHeight;
      this.rootGap = rootGap;
      this.sideMargin = sideMargin;
      this.topMargin = topMargin;
      this.bottomMargin = bottomMargin;
      this.rowGap = rowGap;
      this.rootMaxTextWidth = rootMaxTextWidth;
      this.branchMaxTextWidth = branchMaxTextWidth;
      this.maxBranchLines = maxBranchLines;
    }
  }

  static final class Root {
    final String text;
    final List<String> lines;
    final float textPx, x, y, w, h;

    Root(String text, List<String> lines, float textPx, float x, float y, float w, float h) {
      this.text = text;
      this.lines = lines;
      this.textPx = textPx;
      this.x = x;
      this.y = y;
      this.w = w;
      this.h = h;
    }
  }

  static final class Node {
    final String text;
    final List<String> lines;
    final float textPx, x, y, w, h;

    Node(String text, List<String> lines, float textPx, float x, float y, float w, float h) {
      this.text = text;
      this.lines = lines;
      this.textPx = textPx;
      this.x = x;
      this.y = y;
      this.w = w;
      this.h = h;
    }

    boolean contains(float px, float py) {
      return px >= x && px <= x + w && py >= y && py <= y + h;
    }

    String joined() {
      return String.join("", lines);
    }
  }

  static final class Result {
    final float width, height;
    final Root root;
    final List<Node> nodes;

    Result(float width, float height, Root root, List<Node> nodes) {
      this.width = width;
      this.height = height;
      this.root = root;
      this.nodes = nodes;
    }
  }

  private MindmapLayout() {}

  static Result compute(
      String rootText, List<String> branches, Spec spec, Measure measure) {
    String rootFull = rootText == null ? "" : rootText.trim();
    if (rootFull.isEmpty()) rootFull = "브리핑";
    List<String> rootLines = wrap(rootFull, spec.rootMaxTextWidth, spec.rootPx, measure);
    float rootTw = Math.max(spec.rootPx, maxLineWidth(rootLines, spec.rootPx, measure));
    float rootW = rootTw + spec.rootPadX * 2f;
    float rootH =
        Math.max(spec.minRootHeight, rootLines.size() * spec.rootLineHeight + spec.rootPadY * 2f);

    List<Integer> left = new ArrayList<>(), right = new ArrayList<>();
    List<String> texts = branches == null ? Collections.emptyList() : branches;
    for (int i = 0; i < texts.size(); i++) (i % 2 == 0 ? left : right).add(i);

    float[] wArr = new float[texts.size()], hArr = new float[texts.size()];
    @SuppressWarnings("unchecked")
    List<String>[] linesArr = new List[texts.size()];
    float[] pxArr = new float[texts.size()];
    for (int i = 0; i < texts.size(); i++) {
      String full = texts.get(i) == null ? "" : texts.get(i).trim();
      Choice ch = chooseBranchFont(full, spec.branchMaxTextWidth, spec, measure);
      linesArr[i] = ch.lines;
      pxArr[i] = ch.px;
      float tw = maxLineWidth(ch.lines, ch.px, measure);
      wArr[i] = Math.max(spec.minBranchHeight, tw + spec.branchPadX * 2f);
      hArr[i] =
          Math.max(
              spec.minBranchHeight,
              ch.lines.size() * spec.branchLineHeight + spec.branchPadY * 2f);
    }

    float leftW = columnWidth(left, wArr);
    float rightW = columnWidth(right, wArr);
    float leftH = stackHeight(left, hArr, spec.rowGap);
    float rightH = stackHeight(right, hArr, spec.rowGap);
    float contentH = Math.max(rootH, Math.max(leftH, rightH));
    float width = spec.sideMargin * 2f + leftW + spec.rootGap + rootW + spec.rootGap + rightW;
    float height = spec.topMargin + contentH + spec.bottomMargin;

    float rootX = spec.sideMargin + leftW + spec.rootGap;
    float rootY = spec.topMargin + (contentH - rootH) / 2f;
    Root root = new Root(rootFull, rootLines, spec.rootPx, rootX, rootY, rootW, rootH);

    float[] xArr = new float[texts.size()], yArr = new float[texts.size()];
    placeSide(left, -1, leftH, contentH, rootX, rootW, wArr, hArr, xArr, yArr, spec);
    placeSide(right, 1, rightH, contentH, rootX, rootW, wArr, hArr, xArr, yArr, spec);

    List<Node> nodes = new ArrayList<>(texts.size());
    for (int i = 0; i < texts.size(); i++) {
      String full = texts.get(i) == null ? "" : texts.get(i).trim();
      nodes.add(new Node(full, linesArr[i], pxArr[i], xArr[i], yArr[i], wArr[i], hArr[i]));
    }
    return new Result(width, height, root, nodes);
  }

  private static final class Choice {
    final List<String> lines;
    final float px;

    Choice(List<String> lines, float px) {
      this.lines = lines;
      this.px = px;
    }
  }

  // 기본 글자 크기부터 조금씩 줄여 보며 목표 줄 수(maxBranchLines) 안에 들어오는 가장 큰 크기를 고른다.
  // 최소 크기로도 줄 수가 넘치면 모든 글자를 줄바꿈한 채로 그대로 보여 준다(글자를 자르지 않는다).
  static Choice chooseBranchFont(String text, float maxWidth, Spec spec, Measure measure) {
    float size = spec.branchPx;
    float min = Math.min(spec.minBranchPx, spec.branchPx);
    List<String> best = wrap(text, maxWidth, size, measure);
    if (spec.maxBranchLines <= 0 || best.size() <= spec.maxBranchLines) return new Choice(best, size);
    float step = Math.max(1f, (spec.branchPx - min) / 4f);
    for (float s = spec.branchPx - step; s >= min - 0.01f; s -= step) {
      List<String> lines = wrap(text, maxWidth, s, measure);
      best = lines;
      size = s;
      if (lines.size() <= spec.maxBranchLines) return new Choice(lines, s);
    }
    return new Choice(wrap(text, maxWidth, min, measure), min);
  }

  private static float columnWidth(List<Integer> ids, float[] wArr) {
    float max = 0;
    for (int i : ids) max = Math.max(max, wArr[i]);
    return max;
  }

  private static float stackHeight(List<Integer> ids, float[] hArr, float gap) {
    float total = 0;
    for (int i = 0; i < ids.size(); i++) {
      if (i > 0) total += gap;
      total += hArr[ids.get(i)];
    }
    return total;
  }

  private static void placeSide(
      List<Integer> ids,
      int side,
      float sideH,
      float contentH,
      float rootX,
      float rootW,
      float[] wArr,
      float[] hArr,
      float[] xArr,
      float[] yArr,
      Spec spec) {
    float y = spec.topMargin + (contentH - sideH) / 2f;
    for (int idx : ids) {
      // 왼쪽 가지는 오른쪽 끝을 주제 알약 옆에 맞추고, 오른쪽 가지는 왼쪽 끝을 맞춘다.
      xArr[idx] = side < 0 ? rootX - spec.rootGap - wArr[idx] : rootX + rootW + spec.rootGap;
      yArr[idx] = y;
      y += hArr[idx] + spec.rowGap;
    }
  }

  private static float maxLineWidth(List<String> lines, float sizePx, Measure measure) {
    if (lines == null) return 0;
    float max = 0;
    for (String line : lines) max = Math.max(max, measure.width(line, sizePx));
    return max;
  }

  // v1.2.1: 글자를 자르지 않고 maxWidth 안에 들어오도록 줄을 나눈다.
  // - 공백(어절) 단위로 줄을 바꾼다('일상 대화'가 '일상 대' / '화'로 끊기지 않게).
  // - 어절 하나가 maxWidth 보다 클 때만 그 어절을 글자 단위로 나눈다.
  static List<String> wrap(String text, float maxWidth, float sizePx, Measure measure) {
    List<String> out = new ArrayList<>();
    if (text == null) return out;
    String s = text.trim().replaceAll("\\s+", " ");
    if (s.isEmpty()) return out;
    if (measure.width(s, sizePx) <= maxWidth) {
      out.add(s);
      return out;
    }
    StringBuilder line = new StringBuilder();
    for (String word : s.split(" ")) {
      if (word.isEmpty()) continue;
      if (line.length() == 0) {
        if (measure.width(word, sizePx) <= maxWidth) line.append(word);
        else appendBrokenWord(out, line, word, maxWidth, sizePx, measure);
        continue;
      }
      String candidate = line + " " + word;
      if (measure.width(candidate, sizePx) <= maxWidth) {
        line.setLength(0);
        line.append(candidate);
      } else {
        out.add(line.toString());
        line.setLength(0);
        if (measure.width(word, sizePx) <= maxWidth) line.append(word);
        else appendBrokenWord(out, line, word, maxWidth, sizePx, measure);
      }
    }
    if (line.length() > 0) out.add(line.toString());
    if (out.isEmpty()) out.add(s);
    return out;
  }

  // maxWidth 보다 큰 어절 하나만 글자 단위로 나눈다. 마지막 조각은 line 에 남겨 다음 어절과 잇는다.
  private static void appendBrokenWord(
      List<String> out, StringBuilder line, String word, float maxWidth, float sizePx, Measure measure) {
    for (int i = 0; i < word.length(); i++) {
      char ch = word.charAt(i);
      String candidate = line + String.valueOf(ch);
      if (line.length() > 0 && measure.width(candidate, sizePx) > maxWidth) {
        out.add(line.toString());
        line.setLength(0);
      }
      line.append(ch);
    }
  }
}

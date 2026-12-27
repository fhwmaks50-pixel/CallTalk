package kr.hyuni.callbackup;

// One draft is pinned to the exact revision and position selected, including repeated lines.
final class BubbleEdit {
  final Transcript source;
  final int index;
  final Transcript.Line line;
  boolean swapped;
  String text;

  BubbleEdit(Transcript source, int index) {
    this.source = source;
    this.index = index;
    this.line = source.lines.get(index);
    text = line.body;
  }

  String speaker() {
    if (swapped) return line.me() ? "상대" : "나";
    return line.who.isEmpty() ? "상대" : line.who;
  }

  String cleaned() {
    return text.trim().replaceAll("[\\r\\n\\u2028\\u2029]+", " ");
  }

  boolean dirty() {
    return swapped || !text.equals(line.body);
  }

  boolean valid() {
    return !cleaned().isEmpty() && (swapped || !cleaned().equals(line.body));
  }

  String next() {
    if (!valid()) throw new IllegalStateException("empty or unchanged");
    return source.edit(index, cleaned(), swapped);
  }

  // 편집을 시작한 뒤 다른 대사가 추가되는 등 문서가 바뀌었을 때, 같은 말풍선을 현재 문서에서 찾는다.
  // 정확히 하나만 일치하면 그 위치를, 아니면 -1을 돌려준다(엉뚱한 말풍선 덮어쓰기 방지).
  static int locate(Transcript current, BubbleEdit edit) {
    if (current == null || edit == null || edit.line == null) return -1;
    int i = edit.index;
    if (i >= 0 && i < current.lines.size()) {
      Transcript.Line l = current.lines.get(i);
      if (l.body.equals(edit.line.body) && l.who.equals(edit.line.who) && l.ms == edit.line.ms)
        return i;
    }
    int found = -1;
    for (int k = 0; k < current.lines.size(); k++) {
      Transcript.Line l = current.lines.get(k);
      if (l.body.equals(edit.line.body) && l.who.equals(edit.line.who) && l.ms == edit.line.ms) {
        if (found >= 0) return -1;
        found = k;
      }
    }
    return found;
  }

  static boolean needsWrite(String before, String next, String remote) throws java.io.IOException {
    if (remote.equals(next)) return false;
    if (!remote.equals(before)) throw new java.io.IOException("conflict");
    return true;
  }

  static boolean strongTag(String tag) {
    return tag != null && tag.matches("\"[^\"\\s]+\"");
  }
}

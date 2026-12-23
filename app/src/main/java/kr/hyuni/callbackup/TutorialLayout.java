package kr.hyuni.callbackup;

// v1.0.1: 순수 배치 계산. Tutorial 카드가 상태바·내비게이션 바·컷아웃 안전 영역 밖으로
// 밀려 잘리지 않도록 topMargin / bottomMargin 을 안전 영역 안쪽으로 클램프한다.
// 오버레이 기준 픽셀 좌표를 받아 픽셀 여백을 돌려준다(안드로이드 API 없음 → 단위 테스트).
final class TutorialLayout {
  private TutorialLayout() {}

  // 화면 전체를 차지하는 대상(예: 목록 전체 list)인지. 거의 다 덮으면 구멍 위치 대신
  // 기본(하단) 자리에 카드를 둔다.
  static boolean fullScreenTarget(
      int targetTop, int targetBottom, int overlayH, int safeTop, int safeBottom) {
    int visible = Math.max(1, overlayH - safeTop - safeBottom);
    int from = Math.max(targetTop, safeTop);
    int to = Math.min(targetBottom, overlayH - safeBottom);
    int covered = Math.max(0, to - from);
    return covered * 100 >= visible * 60;
  }

  // 대상 아래쪽에 카드를 두는 경우(gravity TOP)의 topMargin.
  static int topMargin(
      int overlayH, int cardH, int targetBottom, int safeTop, int safeBottom, int gap) {
    int min = safeTop + gap;
    int max = Math.max(min, overlayH - cardH - safeBottom - gap);
    return clamp(targetBottom + gap, min, max);
  }

  // 대상 위쪽에 카드를 두는 경우(gravity BOTTOM)의 bottomMargin.
  static int bottomMargin(
      int overlayH, int cardH, int targetTop, int safeTop, int safeBottom, int gap) {
    int min = safeBottom + gap;
    int max = Math.max(min, overlayH - cardH - safeTop - gap);
    return clamp(overlayH - targetTop + gap, min, max);
  }

  // 대상이 없거나 화면 전체가 대상일 때의 기본 bottomMargin(안전 하단 + 여백).
  static int baseBottom(int safeBottom, int gap) {
    return safeBottom + gap;
  }

  static int clamp(int value, int min, int max) {
    if (max < min) max = min;
    return Math.max(min, Math.min(max, value));
  }

  // v1.0.2: 윈도우 기준 인셋을 특정 뷰의 로컬 좌표 기준으로 바꾼다.
  // 뷰가 이미 시스템 바 바깥에 배치돼 있으면(예: 부모가 fitsSystemWindows 패딩을 준 경우) 0 이 되어
  // 중복 패딩이 생기지 않는다. 창 끝(오른쪽·아래쪽) 쪽 인셋도 같은 원리로 계산한다.
  static int localInset(int windowInset, int viewStartInWindow) {
    return Math.max(0, windowInset - Math.max(0, viewStartInWindow));
  }

  static int localEndInset(int windowInset, int windowSize, int viewEndInWindow) {
    if (windowSize <= 0) return Math.max(0, windowInset);
    return Math.max(0, windowInset - Math.max(0, windowSize - viewEndInWindow));
  }

  // 13단계 전체 중 지금 몇 번째인지 표시 문자열. index 0, displayOffset 8, total 13 → "9 / 13".
  static String stepLabel(int index, int displayOffset, int displayTotal) {
    int total = displayTotal > 0 ? displayTotal : displayOffset + index + 1;
    return (displayOffset + index + 1) + " / " + total;
  }
}

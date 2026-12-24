package kr.hyuni.callbackup;

// v1.2.0: 통화 목록 당겨서 새로고침 상태 규칙(순수 자바).
final class PullRefresh {
  private PullRefresh() {}

  // 이미 새로고침 중이거나 다중 선택 중이면 당겨서 새로고침을 시작하지 않는다.
  static boolean canStart(boolean refreshing, boolean selecting) {
    return !refreshing && !selecting;
  }

  // 목록 동기화가 끝났거나 실패하면 회전 표시를 멈춘다.
  static boolean shouldStop(boolean done, boolean failed) {
    return done || failed;
  }
}

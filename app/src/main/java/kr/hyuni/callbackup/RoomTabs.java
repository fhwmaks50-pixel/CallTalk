package kr.hyuni.callbackup;

// v1.2.0: 통화녹음 방의 듣기 | 브리핑 탭 표시 규칙(순수 자바).
// 예전에는 5분 이상 통화에만 탭을 보여 줬지만, 이제는 짧은 통화에서도 한 줄 요약·브리핑·마인드맵·
// 회의록·인터뷰를 만들 수 있도록 모든 방에서 탭을 보여 준다.
final class RoomTabs {
  private RoomTabs() {}

  // 녹음 길이(lengthMs, 모르면 -1)와 상관없이 듣기 | 브리핑 탭을 보여 준다.
  static boolean visible(boolean local, long lengthMs) {
    return true;
  }

  // 전사된 대화가 하나도 없으면 브리핑 대신 '아직 전사한 대화가 없어요' 안내를 보여 준다.
  static boolean briefable(int lineCount) {
    return lineCount > 0;
  }
}

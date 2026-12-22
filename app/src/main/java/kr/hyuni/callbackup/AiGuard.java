package kr.hyuni.callbackup;

// 개인정보 경계: 언제 AI 서버로 통화 내용을 보내도 되는지 한곳에서 판단한다(순수 자바).
// - 로컬 전용 모드에서는 자동 전송(검색·자동 전사·맥락 교정)을 절대 하지 않는다.
// - 엔진 사용 스위치(AiKeys.on)가 꺼진 엔진은 키가 있어도 쓰지 않는다.
final class AiGuard {
  static boolean aiSearchAllowed(
      boolean localOnly, boolean online, boolean engineOn, boolean hasKey) {
    return !localOnly && online && engineOn && hasKey;
  }

  // 사용자가 직접 '다시 정리'나 '저장'처럼 명시적으로 누른 경우에만 로컬 모드에서도 허용.
  static boolean explicitSendAllowed(boolean engineOn, boolean hasKey) {
    return engineOn && hasKey;
  }

  static boolean autoTranscribeAllowed(
      boolean localOnly, boolean online, String engine, boolean engineOn, boolean hasKey) {
    return !localOnly && online && engine != null && !engine.isEmpty() && engineOn && hasKey;
  }

  static boolean contextCorrectAllowed(boolean localOnly, boolean online, boolean engineOn) {
    return !localOnly && online && engineOn;
  }
}

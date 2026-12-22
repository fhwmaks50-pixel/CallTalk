package kr.hyuni.callbackup;

// 백업 없이 로컬로만 쓰는 동안 Google Drive가 있어야 안전한 기능(폰에 남은 녹음 정리·
// 백업 조건·자동 백업)을 잠근다. Drive 계정이 연결되면(owner가 비어 있지 않으면) 잠금이 모두 풀린다.
// 단, 사용자가 '백업 없이 로컬로만 쓰기'를 고른 표시(prefLocal)가 남아 있는 동안에는
// Drive 로그인이 확인되어 그 표시를 지우기 전까지 잠금을 유지한다.
// 순수 자바라 단위 테스트로 바로 검증한다.
final class LocalModeLocks {
  static final String PREF_LOCAL = "localMode";
  static final String CAPTION = "Google Drive 연결 시 열림";
  static final String UNLOCK_MESSAGE = "Google Drive를 연결하면 열려요";
  static final String[] LOCKED_FEATURES = {"폰에 남은 녹음 정리", "백업 조건", "자동 백업"};

  // 사용자가 '백업 없이 로컬로만 쓰기'를 골랐고 아직 Drive에 연결하지 않은 상태.
  static boolean isLocalMode(String owner, boolean prefLocal) {
    return prefLocal && (owner == null || owner.isEmpty());
  }

  // Drive 백업이 없으면(연결 전이면) 또는 로컬 전용 표시가 남아 있으면 잠근다.
  // 로컬 전용 표시는 Drive 로그인 완료에서만 명시적으로 지운다(prefLocal=false).
  static boolean locked(String owner, boolean prefLocal) {
    if (prefLocal) return true;
    return owner == null || owner.isEmpty();
  }

  static boolean unlocked(String owner, boolean prefLocal) {
    return !locked(owner, prefLocal);
  }

  static boolean canChangePolicy(String owner) {
    return owner != null && !owner.isEmpty();
  }

  static boolean canEnableBackup(String owner) {
    return owner != null && !owner.isEmpty();
  }

  // 잠긴 동안 원본 삭제 정책은 언제나 '지우지 않기(0)'로 고정한다.
  static int forcedPolicy(int policy, String owner, boolean prefLocal) {
    return locked(owner, prefLocal) ? 0 : policy;
  }

  // Drive에 연결되는 순간 로컬 전용 표시를 내려 모든 잠금을 푼다.
  static boolean shouldClearLocalMode(String owner) {
    return owner != null && !owner.isEmpty();
  }
}

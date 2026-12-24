package kr.hyuni.callbackup;

import java.util.*;
import java.util.regex.*;

// 기존 미정리 녹음 천천히 정리(v2.10) 정책. 순수 자바라 단위 테스트로 바로 검증한다.
// - 사용자가 명시적으로 켰을 때만, 백업 조건(Wi-Fi·충전·배터리 하한)을 만족할 때만 돈다.
// - 최신순으로 1건씩, 하루 한도(20/50/100건) 안에서만 처리한다.
// - 429(한도)·401(인증)을 만나면 그 자리에서 멈추고 날짜/사유를 남긴다(429는 다음 날 자동 해제).
// - 로컬 전용 모드에서는 어떤 경우에도 외부 전송 0.
final class BacklogPolicy {
  static final String PREF_ON = "backlogOn";
  static final String PREF_CAP = "backlogCap";
  static final String PREF_DAY = "backlogDay";
  static final String PREF_COUNT = "backlogCount";
  static final String PREF_STOP = "backlogStop";
  static final String PREF_STOP_DAY = "backlogStopDay";
  static final String PREF_STOP_AT = "backlogStopAt";
  static final String PREF_SKIP = "backlogSkip_";

  static final int[] CAP_CHOICES = {20, 50, 100};
  static final int DEFAULT_CAP = 50;
  // 항목 사이 냉각(15~30초 범위): 공급자 한도에 무례하지 않게 천천히.
  static final long COOLDOWN_MS = 20000L;
  // 한 번 도는 동안 처리할 최대 건수(15분 주기 작업이 이어서 받는다).
  static final int MAX_PER_RUN = 4;
  // 방금 들어온 새 녹음은 실시간 자동 정리 몫으로 남겨 두고, 이 시간이 지난 것만 천천히 집는다.
  static final long FRESH_GRACE_MS = 30L * 60 * 1000;

  static final String STOP_NONE = "", STOP_429 = "429", STOP_401 = "401";
  static final String STATUS_LOCAL_ONLY = "로컬 전용 모드에서는 꺼져 있어요";
  static final String STATUS_OFF = "꺼져 있어요 · 켜면 천천히 정리해요";
  static final String STATUS_429 = "429 한도로 오늘 중단";
  static final String STATUS_401 = "인증 오류로 중단 — 키 확인";

  private static final Pattern ERR_429 = Pattern.compile("\\b(?:HTTP|Gemini)\\s+429\\b");
  private static final Pattern ERR_AUTH = Pattern.compile("\\b(?:HTTP|Gemini)\\s+(?:401|403)\\b");

  static final class Audio {
    final String id, name, parent;
    final long recorded, size;

    Audio(String id, String name, String parent, long recorded, long size) {
      this.id = id == null ? "" : id;
      this.name = name == null ? "" : name;
      this.parent = parent == null ? "" : parent;
      this.recorded = recorded;
      this.size = size;
    }
  }

  static int sanitizeCap(int cap) {
    for (int choice : CAP_CHOICES) if (choice == cap) return cap;
    return DEFAULT_CAP;
  }

  static String capLabel(int cap) {
    return sanitizeCap(cap) + "건";
  }

  // 어제 이전에 저장된 횟수는 오늘 몫으로 세지 않는다(날짜가 바뀌면 0부터).
  static int countForDay(String storedDay, int storedCount, String today) {
    if (today == null || !today.equals(storedDay == null ? "" : storedDay)) return 0;
    return Math.max(0, storedCount);
  }

  static int remaining(int todayCount, int cap) {
    return Math.max(0, sanitizeCap(cap) - Math.max(0, todayCount));
  }

  static boolean capReached(int todayCount, int cap) {
    return remaining(todayCount, cap) <= 0;
  }

  static int allowedThisRun(int remainingToday, int perRun) {
    int budget = perRun <= 0 ? MAX_PER_RUN : perRun;
    return Math.max(0, Math.min(remainingToday, budget));
  }

  // 429는 기록한 날짜 당일에만 유효하고 다음 날 자동으로 풀린다. 401은 사용자가 키를 고치거나
  // 다시 켤 때까지 유지된다.
  static String normalizeStop(String stop, String stopDay, String today) {
    String s = stop == null ? "" : stop;
    if (STOP_429.equals(s)) {
      return today != null && today.equals(stopDay == null ? "" : stopDay) ? STOP_429 : STOP_NONE;
    }
    if (STOP_401.equals(s)) return STOP_401;
    return STOP_NONE;
  }

  static boolean shouldStop(String stop, String stopDay, String today) {
    return !normalizeStop(stop, stopDay, today).isEmpty();
  }

  // 오류 메시지에서 즉시 멈춰야 하는 종류를 고른다. 429(한도)·401/403(인증) 외에는 "".
  static String stopOnError(String message) {
    String m = message == null ? "" : message;
    if (ERR_429.matcher(m).find()) return STOP_429;
    if (ERR_AUTH.matcher(m).find()) return STOP_401;
    return STOP_NONE;
  }

  // 설정 카드 아래 한 줄 상태 문구.
  static String status(
      boolean enabled,
      boolean localOnly,
      int todayCount,
      int cap,
      String stop,
      String stopDay,
      String today) {
    if (localOnly) return STATUS_LOCAL_ONLY;
    if (!enabled) return STATUS_OFF;
    String active = normalizeStop(stop, stopDay, today);
    if (STOP_401.equals(active)) return STATUS_401;
    if (STOP_429.equals(active)) return STATUS_429;
    int capn = sanitizeCap(cap);
    int count = Math.max(0, Math.min(todayCount, capn));
    if (count >= capn) return "오늘 " + capn + "/" + capn + "건 · 내일 이어서";
    if (count > 0) return "오늘 " + count + "/" + capn + "건 · 진행 중";
    return "오늘 0/" + capn + "건 · 대기 중";
  }

  // 기존 백업 조건(와이파이·충전·배터리 하한)을 그대로 따른다. 로컬 전용·꺼짐이면 언제나 막는다.
  static boolean conditionsAllow(
      boolean enabled,
      boolean localOnly,
      boolean wifi,
      boolean charging,
      int battery,
      boolean wifiOnly,
      boolean chargeOnly,
      int minBattery) {
    if (!enabled || localOnly) return false;
    return BackupPolicy.allows(wifi, charging, battery, wifiOnly, chargeOnly, minBattery);
  }

  static boolean canRun(
      boolean enabled,
      boolean localOnly,
      boolean conditionsOk,
      String stop,
      String stopDay,
      String today,
      int todayCount,
      int cap) {
    if (!enabled || localOnly || !conditionsOk) return false;
    if (shouldStop(stop, stopDay, today)) return false;
    return remaining(todayCount, cap) > 0;
  }

  // v1.2.0: 켜져 있고 키가 있는 원격 전사 엔진을 우선순위 순서대로 모두(1순위 → 다음 순위 …).
  // 1순위가 용량 초과·전사 실패로 막히면 다음 엔진으로 자동 전환한다. whisper·꺼진 엔진은 제외.
  static List<String> readyEngines(String priorityCsv, Set<String> enabled, Set<String> keys) {
    List<String> remote = new ArrayList<>();
    for (String id : EngineSettings.parsePriority(priorityCsv == null ? "" : priorityCsv, false))
      if (EngineSettings.isEngine(id)) remote.add(id);
    return EngineSettings.readyList(remote, enabled, keys);
  }

  // 사용자가 켠 엔진 중 키가 있는 것만, 저장된 순위 순서(1순위 → …)로 고른다.
  // 꺼 둔 엔진은 키가 있어도 절대 고르지 않으며, 원격 전송 엔진만 후보로 둔다.
  static String pickEngine(String priorityCsv, Set<String> enabled, Set<String> keys) {
    List<String> ready = readyEngines(priorityCsv, enabled, keys);
    return ready.isEmpty() ? "" : ready.get(0);
  }

  // 이미 대화 정리본(.txt)이 있는지: 같은 이름 계열(stem) 또는 같은 audioId를 가리키는 .txt.
  static boolean hasTranscript(
      String audioName, String audioId, Set<String> txtStems, Set<String> txtAudioIds) {
    if (audioName != null && txtStems != null && txtStems.contains(Transcript.stem(audioName)))
      return true;
    return audioId != null
        && !audioId.isEmpty()
        && txtAudioIds != null
        && txtAudioIds.contains(audioId);
  }

  // 오래된(기존) 녹음만 대상으로 한다. 시각을 모르면(0) 오래된 것으로 본다.
  static boolean oldEnough(long recorded, long now) {
    return recorded <= 0 || now - recorded >= FRESH_GRACE_MS;
  }

  // 백업 시각(appProperties.recorded 또는 파일 수정시각) 기준 최신순.
  static List<Audio> newestFirst(Collection<Audio> in) {
    List<Audio> out = new ArrayList<>(in == null ? Collections.<Audio>emptyList() : in);
    out.sort(
        Comparator.comparingLong((Audio a) -> a.recorded)
            .reversed()
            .thenComparing(a -> a.name));
    return out;
  }
}

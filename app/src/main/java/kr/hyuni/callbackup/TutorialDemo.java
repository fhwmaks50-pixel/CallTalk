package kr.hyuni.callbackup;

// v1.0.1: 인터랙티브 튜토리얼이 실제 통화 목록·대화 대신 보여 주는 100% 가상 데모 데이터와
// 1~8/13단계 안내 문구. 실제 사용자 이름·번호·통화 내용은 절대 넣지 않는다.
// v1.0.2: 9~13/13 은 실제 AI 대화 정리 설정 화면 위 카드별 스포트라이트(AiGuide)로 이어진다.
// 순수 자바(안드로이드 API 없음)라 단위 테스트로 검증한다.
final class TutorialDemo {
  private TutorialDemo() {}

  static final String LIST_TITLE = "통화";
  static final String STATUS = "전체 5건   ·   ↻ 새로고침";

  static final class Call {
    final String name, when, preview;
    final boolean ai; // AI가 추천한 이름이면 true → 이름 옆에 AI 마크(ai_badge.png)

    Call(String name, boolean ai, String when, String preview) {
      this.name = name;
      this.ai = ai;
      this.when = when;
      this.preview = preview;
    }
  }

  static final Call[] CALLS = {
    new Call("김민수", false, "23.12.18  19:42", "오늘 저녁에 시간 돼? 근처에 새로 생긴 식당 같이 가자."),
    new Call("오늘의 카페 예약", false, "23.12.17  11:05", "예약하신 오늘 오후 3시 창가 자리 준비됐어요."),
    new Call("열쇠 수리점", true, "23.12.16  09:18", "출입문 손잡이 수리 예약을 확인했습니다. 오후에 방문할게요."),
    new Call("택배 기사님", true, "23.12.15  14:30", "문 앞에 택배 두고 갔습니다. 확인 부탁드려요."),
    new Call("치과 예약", false, "23.12.14  16:02", "다음 주 화요일 오전 10시 정기 검진 예약 안내드려요.")
  };

  // 3/13(이름+AI 마크)와 4/13(대화방 들어가기)에서 비추는 가상 행.
  static final String FOCUS_CALL = "열쇠 수리점";

  static final String ROOM_NAME = "열쇠 수리점";
  static final String ROOM_WHEN = "2023.12.16 09:18";
  static final String ROOM_BADGE = "2023.12.16 09:18 · 1분 24초";
  static final String PLAYER_TIME = "00:12 / 01:24";
  static final String ALIAS_LABEL = "AI 별칭";
  static final String ALIAS_HINT = "눌러서 이름 바꾸기";

  static final class Bubble {
    final boolean mine;
    final String text, stamp;

    Bubble(boolean mine, String stamp, String text) {
      this.mine = mine;
      this.stamp = stamp;
      this.text = text;
    }
  }

  static final Bubble[] BUBBLES = {
    new Bubble(false, "00:02", "안녕하세요, 열쇠 수리점입니다. 어떤 문제로 연락 주셨어요?"),
    new Bubble(true, "00:05", "현관문 손잡이가 헐거워져서요. 오늘 방문 가능할까요?"),
    new Bubble(false, "00:08", "네, 오후 두 시쯤 방문 가능해요. 주소를 알려 주시겠어요?"),
    new Bubble(true, "00:11", "네, 바로 문자로 보내 드릴게요.")
  };

  // 1~8/13단계 제목·본문(9~13/13는 AiGuide 카드별 스포트라이트).
  static final String[] TITLES = {
    "상단 바: 찾기와 설정",
    "통화 목록 새로고침",
    "연락처 & AI 이름 추천",
    "대화방 들어가기",
    "말풍선 탭해서 재생",
    "말풍선 길게 눌러 수정",
    "상단 도구 모음 (검색·메뉴)",
    "하단 미니 플레이어 / AI 별칭"
  };

  static final String[] BODIES = {
    "돋보기를 누르면 이름이나 대화 내용으로 찾을 수 있어요. 오른쪽 설정(⚙︎)에서 백업 조건과 AI 대화 정리를 바꿔요.",
    "전체 건수를 누르면 Google Drive에서 최신 목록을 다시 불러와요.",
    "연락처에 등록된 번호는 그대로 가져오고, 모르는 번호는 AI가 추천한 이름으로 등록돼요. **AI가 지어 준 이름 옆엔 AI 마크가 붙고**, 눌러서 언제든 직접 바꿀 수 있어요!",
    "이 대화방을 눌러 들어가 보세요.",
    "말풍선을 누르면 그 시각부터 바로 재생돼요.",
    "길게 누르면 내용이나 화자를 수정할 수 있어요.",
    "🔍로 대화 검색, ≡ 메뉴에서 나↔상대 화자 뒤집기·셀프 화자 수정·다시 정리를 쓸 수 있어요.",
    "여기서 재생을 조절하고 대화를 편하게 이어 볼 수 있어요."
  };

  static final int DEMO_STEPS = 8; // 1~8/13: 가짜 목록·가짜 대화방
  static final int STEP_COUNT = 13; // 1~8 데모 + 9~13 실제 AI 대화 정리 설정 카드 5개
}

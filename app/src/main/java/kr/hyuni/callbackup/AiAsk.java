package kr.hyuni.callbackup;

// 「내 AI에게 부탁하기」(v1.0.3): 엔진 카드마다 있는 복사 버튼이 클립보드에 넣는 요청문.
// 사용자가 평소 쓰는 AI(채팅·비서)에 붙여넣으면 API 키 발급을 대신 받거나, 스마트폰으로
// 쉽게 발급하는 방법을 단계별로 안내받도록 하는 평범한 한국어 문구다.
// 공개 앱(MIT)에 들어가는 문구이므로 특정 서비스의 내부 명령어·비공개 도구 이름·개인 정보는
// 절대 넣지 않는다. 순수 자바라 단위 테스트로 문구를 검증한다.
final class AiAsk {
  private AiAsk() {}

  static final String BUTTON = "내 AI에게 부탁하기";
  static final String TITLE = "내 AI에게 부탁하기";
  static final String COPIED_LINE = "사용 중인 AI에게 붙여넣어 주세요.";
  static final String COPIED_MESSAGE = "복사했어요. " + COPIED_LINE;
  static final String FAILED_MESSAGE = "복사하지 못했어요. 아래 문구를 길게 눌러 직접 복사해 주세요.";
  static final String CLIP_LABEL = "CallTalk 내 AI에게 부탁하기";
  static final String HINT = "복사한 문구를 평소 쓰는 AI 채팅에 붙여넣으면 키 발급을 도와줘요";

  // 반드시 그대로 들어가야 하는 취지 문장(사용자 확정, 2026-12-23).
  static final String PHONE_FALLBACK =
      "당신이 직접 웹 브라우저에 접속해 발급해 주기 어렵다면, 사용자의 스마트폰으로 가장 쉽고 간단하게 구하는 방법을 단계별로 안내해 줘.";

  static final String APP_CONTEXT =
      "안드로이드 앱 'CallTalk'(통화 녹음 정리 앱)에 붙여넣을 %s API 키가 필요해요.";

  static final String HANDOVER =
      "가능하면 당신이 직접 %s에 접속해 API 키를 새로 만들어 주고, 제가 CallTalk 앱의 키 입력 칸에 그대로 붙여넣을 수 있게 전달해 주세요.";
  static final String HANDOVER_EXTRA_SAFE =
      "키를 채팅에 평문으로 남기는 게 걱정되면 안전하게 전달할 수 있는 방법을 써 주세요.";
  static final String HANDOVER_EXTRA_DEEPGRAM =
      "키는 만든 직후에만 보여 주니 그때 바로 알려 주세요.";
  static final String HANDOVER_EXTRA_OPENAI =
      "키는 만든 직후 한 번만 보여 주니 그때 바로 알려 주세요.";

  static String dialogTitle(String engine) {
    String name = EngineSettings.name(engine);
    return name.isEmpty() ? TITLE : name + " · " + TITLE;
  }

  // 엔진별 요청문. whisper(온디바이스)처럼 키가 없는 엔진은 빈 문자열.
  static String prompt(String engine) {
    if (EngineSettings.GEMINI.equals(engine)) {
      return String.format(APP_CONTEXT, "Gemini")
          + "\n\n- 발급 페이지: "
          + EngineSettings.siteName(engine)
          + " ("
          + EngineSettings.site(engine)
          + ") → 화면의 'API 키 만들기(Create API key)' 버튼\n"
          + "- 요금: 무료로 쓸 수 있는 범위가 있어요. 유료 결제를 켜지 않으면 무료 한도 안에서만 써요.\n\n"
          + String.format(HANDOVER, EngineSettings.siteName(engine))
          + " "
          + HANDOVER_EXTRA_SAFE
          + "\n"
          + PHONE_FALLBACK;
    }
    if (EngineSettings.DEEPGRAM.equals(engine)) {
      return String.format(APP_CONTEXT, "Deepgram")
          + "\n\n- 발급 페이지: "
          + EngineSettings.siteName(engine)
          + " ("
          + EngineSettings.site(engine)
          + ") → 왼쪽 메뉴 'API Keys' → 'Create a New API Key'\n"
          + "- 요금: 가입하면 $200 무료 체험 크레딧이 들어가고, 다 쓰면 유료예요. 무료 체험 범위 안에서만 쓰고 싶어요.\n\n"
          + String.format(HANDOVER, EngineSettings.siteName(engine))
          + " "
          + HANDOVER_EXTRA_DEEPGRAM
          + " "
          + HANDOVER_EXTRA_SAFE
          + "\n"
          + PHONE_FALLBACK;
    }
    if (EngineSettings.GROQ.equals(engine)) {
      return String.format(APP_CONTEXT, "Groq")
          + "\n\n- 발급 페이지: "
          + EngineSettings.siteName(engine)
          + " ("
          + EngineSettings.site(engine)
          + ") → 왼쪽 메뉴 'API Keys' → 'Create API Key'\n"
          + "- 요금: 무료로 쓸 수 있는 범위가 있어요. 유료 결제를 켜지 않으면 무료 범위 안에서만 써요.\n\n"
          + String.format(HANDOVER, EngineSettings.siteName(engine))
          + " "
          + HANDOVER_EXTRA_SAFE
          + "\n"
          + PHONE_FALLBACK;
    }
    if (EngineSettings.OPENAI.equals(engine)) {
      return String.format(APP_CONTEXT, "OpenAI")
          + "\n\n- 발급 페이지: "
          + EngineSettings.siteName(engine)
          + " ("
          + EngineSettings.site(engine)
          + ") → 'Create new secret key'\n"
          + "- 요금: 유료예요. 사용한 만큼 API 비용이 나오고, 결제 정보(카드) 등록이 필요할 수 있어요.\n\n"
          + String.format(HANDOVER, "OpenAI Platform")
          + " "
          + HANDOVER_EXTRA_OPENAI
          + " "
          + HANDOVER_EXTRA_SAFE
          + "\n"
          + PHONE_FALLBACK;
    }
    return "";
  }
}

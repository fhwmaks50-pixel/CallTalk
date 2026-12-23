package kr.hyuni.callbackup;

import java.util.*;

// v1.0.1: 인터랙티브 튜토리얼 9/9 "AI 방식 선택 & API 설정" 화면의 안내 문구와
// 방식별 장단점 요약 카드. 실제 엔진 구성(EngineSettings·SpeechEngines·LocalModel)과
// 사실이 맞도록 쓰고, 순수 자바라 단위 테스트로 문구를 검증한다.
final class AiGuide {
  private AiGuide() {}

  static final String TITLE = "AI 방식 선택 & API 설정";
  static final String INTRO =
      "원하는 방식을 고르고 API 키를 등록해 두면 통화 요약과 대화 정리를 쓸 수 있어요.";
  static final String PANEL_HINT =
      "아래에서 원하는 방식의 API 키를 붙여넣고 저장을 누르면 바로 준비가 끝나요.";

  static final String GEMINI = "gemini",
      DEEPGRAM = "deepgram",
      GROQ = "groq",
      OPENAI = "openai",
      WHISPER = "whisper";

  static final class Card {
    final String id, name, badge, pros, cons, note;

    Card(String id, String name, String badge, String pros, String cons, String note) {
      this.id = id;
      this.name = name;
      this.badge = badge;
      this.pros = pros;
      this.cons = cons;
      this.note = note;
    }
  }

  // engineReady: whisper.cpp 네이티브 엔진이 실제로 붙어 있는지(LocalModel.engineReady()).
  // modelFileExists: 폰 안에 GGML 모델 파일이 내려받아져 있는지(LocalModel.exists()).
  static List<Card> cards(boolean engineReady, boolean modelFileExists) {
    List<Card> out = new ArrayList<>();
    out.add(
        new Card(
            GEMINI,
            "Gemini",
            "무료",
            "무료로 쓸 수 있는 범위가 넉넉하고 한국어 맥락 파악과 화자 구분이 자연스러워요.",
            "무료 한도를 넘으면 잠시 멈출 수 있어요.",
            null));
    out.add(
        new Card(
            DEEPGRAM,
            "Deepgram",
            "무료 체험",
            "속도가 빠르고 양이 많아도 화자 구분이 안정적이에요. 가입하면 $200 무료 체험이 있어요.",
            "무료 체험 뒤에는 유료 크레딧이 들어가요.",
            null));
    out.add(
        new Card(
            GROQ,
            "Groq",
            "무료",
            "정말 빠르게 변환되고 무료로 쓸 수 있는 구간도 있어요.",
            "통화가 길거나 여럿이 말할 땐 화자 구분이 아쉬울 수 있어요.",
            null));
    out.add(
        new Card(
            OPENAI,
            "ChatGPT (OpenAI)",
            "유료",
            "대화 요약과 문맥을 깔끔하게 다듬는 데 강해요.",
            "사용한 만큼 API 비용이 나와요.",
            null));
    String note;
    if (!engineReady) {
      note =
          modelFileExists
              ? "지금 버전에는 네이티브 엔진이 아직 포함돼 있지 않아요. 모델 파일은 받아 둔 상태예요."
              : "지금 버전에는 모델 파일과 네이티브 엔진이 아직 포함돼 있지 않아요.";
    } else if (!modelFileExists) {
      note = "모델 파일을 내려받아야 쓸 수 있어요.";
    } else {
      note = null;
    }
    out.add(
        new Card(
            WHISPER,
            "온디바이스 (로컬 whisper.cpp)",
            "무료",
            "외부로 통화기록이 전송되지 않고 내부에서 처리해서 외부 유출 없이 안전해요. (무료·오프라인)",
            "배터리 소모가 클 수 있고, 화자 구분이 안 되며 전사 품질이 떨어질 수 있어요.",
            note));
    return out;
  }

  static Card find(List<Card> cards, String id) {
    if (cards == null || id == null) return null;
    for (Card c : cards) if (id.equals(c.id)) return c;
    return null;
  }
}

package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AiGuardTest {
  @Test
  public void localOnlyModeNeverSendsAutomatically() {
    // 로컬 전용 모드에서는 온라인·키·스위치가 다 있어도 AI 검색을 보내지 않는다.
    assertFalse(AiGuard.aiSearchAllowed(true, true, true, true));
    assertFalse(AiGuard.autoTranscribeAllowed(true, true, "gemini", true, true));
    assertFalse(AiGuard.contextCorrectAllowed(true, true, true));
  }

  @Test
  public void switchedOffEngineIsNeverUsed() {
    assertFalse(AiGuard.aiSearchAllowed(false, true, false, true));
    assertFalse(AiGuard.autoTranscribeAllowed(false, true, "groq", false, true));
    assertFalse(AiGuard.contextCorrectAllowed(false, true, false));
    assertFalse(AiGuard.explicitSendAllowed(false, true));
  }

  @Test
  public void allowsWhenOnlineSwitchedOnWithKey() {
    assertTrue(AiGuard.aiSearchAllowed(false, true, true, true));
    assertTrue(AiGuard.autoTranscribeAllowed(false, true, "gemini", true, true));
    assertTrue(AiGuard.contextCorrectAllowed(false, true, true));
    // 사용자가 직접 누른 다시 정리는 로컬 모드에서도 스위치·키만 있으면 허용.
    assertTrue(AiGuard.explicitSendAllowed(true, true));
  }

  @Test
  public void offlineOrMissingKeyOrEngineBlocks() {
    assertFalse(AiGuard.aiSearchAllowed(false, false, true, true));
    assertFalse(AiGuard.aiSearchAllowed(false, true, true, false));
    assertFalse(AiGuard.autoTranscribeAllowed(false, true, "", true, true));
    assertFalse(AiGuard.autoTranscribeAllowed(false, true, null, true, true));
    assertFalse(AiGuard.autoTranscribeAllowed(false, true, "gemini", true, false));
    assertFalse(AiGuard.contextCorrectAllowed(false, false, true));
  }
}

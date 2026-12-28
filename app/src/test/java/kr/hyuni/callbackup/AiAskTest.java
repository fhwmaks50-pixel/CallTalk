package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.junit.Test;

public class AiAskTest {
  // 공개 저장소이므로 금지어 원문은 소스에 적지 않고
  // 소문자 UTF-8의 SHA-256 해시로만 보관한다(GPT 리뷰 M-01).
  // 금지어를 추가할 때는 소문자로 바꾼 단어의 SHA-256 16진수(소문자)를 아래 배열에 넣는다.
  private static final String[] BANNED_SHA256 = {
    "6772b134ff2b116c50dc1cdfb94b255dfa160731a1aad557cf26159e25dbc41d",
    "6d08a4e630e4aa0d5cd873e65aea0a23df42de61073ecb49ef17158fe6a9dcea",
    "378616ed43b6ef63a4c556144b9a041ca5daa2156d64cc05fbc8d6bb1f2dc9b9",
    "e6f0a1fbb43c89196dcfcbef85908f19ab4c5f7cc4f4c452284697757683d7ef",
    "4d7594e57f7d03f35ede2d316cda4cdb7df66b28963738e836a2f16d9fc9eb4d",
    "fae084aab751342cb6dd0a3e588e939530599907debe6467d12547c9bcd95329",
    "117df8e6ff19818e474383bcf5f5e71c052fa4a47426732e88ca0885d60670e0",
    "5454cef7b70ef06442ac60def3ae8f6961ef3f0276e513578cfa135c0d2f8583",
    "937b630c27b8c625f9c22076696abab152567d9a12ecb87247896379002a2715",
    "123c39b6a168307eebd4ac695c77bb9efdf263b34bb57f8e18838db739a81c2b",
    "9d651e88f0f69370f8e14d981bac83eed81c4ee8fb937256033e9100fa7b09d6",
    "9ae7e61153c7f3608eca3752e3a91122a93abf34ad661ec04cc72ef0440edc20",
    "3392438b36049d56f82be347fc3a1c78dbf3a877942110c6a1fb641130ed4ed5"
  };
  // 금지어 최대 길이(문자 수)보다 넉넉히 잡은 검사 창.
  private static final int BANNED_MAX_CHARS = 16;
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (Exception ex) {
      throw new AssertionError(ex);
    }
  }

  private static String sha256Hex(MessageDigest md, String s) {
    md.reset();
    byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
    char[] hex = new char[d.length * 2];
    for (int i = 0; i < d.length; i++) {
      int v = d[i] & 0xff;
      hex[i * 2] = HEX[v >>> 4];
      hex[i * 2 + 1] = HEX[v & 0x0f];
    }
    return new String(hex);
  }

  // 소문자로 바꾼 글에서 금지어 해시와 일치하는 부분 문자열을 찾으면 그 해시를 돌려준다.
  private static String findBanned(String low, Set<String> bannedSha256) {
    MessageDigest md = sha256();
    for (int i = 0; i < low.length(); i++) {
      for (int n = 1; n <= BANNED_MAX_CHARS && i + n <= low.length(); n++) {
        String hex = sha256Hex(md, low.substring(i, i + n));
        if (bannedSha256.contains(hex)) return hex;
      }
    }
    return null;
  }

  @Test
  public void everyEngineHasItsOwnPromptWithRequiredSentence() {
    Set<String> seen = new HashSet<>();
    for (String e : EngineSettings.ENGINES) {
      String p = AiAsk.prompt(e);
      assertFalse(e + " prompt", p.trim().isEmpty());
      assertTrue(e + " required sentence", p.contains(AiAsk.PHONE_FALLBACK));
      assertTrue(e + " app name", p.contains("CallTalk"));
      assertTrue(e + " api key", p.contains("API 키"));
      assertTrue(e + " page name", p.contains(EngineSettings.siteName(e)));
      assertTrue(e + " page url", p.contains(EngineSettings.site(e)));
      assertTrue(e + " free/paid note", p.contains("무료") || p.contains("유료"));
      assertTrue(e + " asks handover", p.contains("부탁") || p.contains("전달해 주세요"));
      assertTrue(e + " safe delivery", p.contains(AiAsk.HANDOVER_EXTRA_SAFE));
      assertTrue(e + " reasonably short", p.length() < 1200);
      assertTrue(e + " distinct", seen.add(p));
    }
    assertEquals(4, seen.size());
  }

  @Test
  public void eachPromptMentionsItsOwnServiceAndPlanCaveat() {
    assertTrue(AiAsk.prompt(EngineSettings.GEMINI).contains("Gemini"));
    assertTrue(AiAsk.prompt(EngineSettings.GEMINI).contains("무료"));
    assertTrue(AiAsk.prompt(EngineSettings.GROQ).contains("Groq"));
    assertTrue(AiAsk.prompt(EngineSettings.GROQ).contains("무료"));
    assertTrue(AiAsk.prompt(EngineSettings.DEEPGRAM).contains("Deepgram"));
    assertTrue(AiAsk.prompt(EngineSettings.DEEPGRAM).contains("$200"));
    assertTrue(AiAsk.prompt(EngineSettings.DEEPGRAM).contains("유료"));
    assertTrue(AiAsk.prompt(EngineSettings.OPENAI).contains("OpenAI"));
    assertTrue(AiAsk.prompt(EngineSettings.OPENAI).contains("유료"));
    // 다른 엔진 이름이 섞여 들어가지 않는다.
    assertFalse(AiAsk.prompt(EngineSettings.GEMINI).contains("Deepgram"));
    assertFalse(AiAsk.prompt(EngineSettings.GROQ).contains("OpenAI"));
    assertFalse(AiAsk.prompt(EngineSettings.OPENAI).contains("Gemini"));
  }

  @Test
  public void whisperAndUnknownEnginesHaveNoPrompt() {
    assertEquals("", AiAsk.prompt(EngineSettings.WHISPER));
    assertEquals("", AiAsk.prompt(""));
    assertEquals("", AiAsk.prompt(null));
    assertEquals("", AiAsk.prompt("unknown"));
  }

  @Test
  public void promptContainsNoPrivateToolsOrPersonalInfo() {
    Set<String> banned = new HashSet<>(Arrays.asList(BANNED_SHA256));
    for (String e : EngineSettings.ENGINES) {
      String low = AiAsk.prompt(e).toLowerCase(Locale.ROOT);
      String hit = findBanned(low, banned);
      assertNull(e + " contains banned term " + hit, hit);
    }
  }

  @Test
  public void bannedHashCheckCatchesAMatchingTerm() {
    // 합성 단어로 검사기 자체가 동작하는지(헛통과가 아닌지) 확인한다.
    String synthetic = "합성금지어";
    Set<String> banned = new HashSet<>();
    banned.add(sha256Hex(sha256(), synthetic));
    assertNotNull(findBanned("앞 " + synthetic + " 뒤", banned));
    assertNull(findBanned("앞 평범한 문장 뒤", banned));
  }

  @Test
  public void dialogCopyAndTitlesAreFriendly() {
    assertEquals("내 AI에게 부탁하기", AiAsk.BUTTON);
    assertTrue(AiAsk.COPIED_MESSAGE.contains("사용 중인 AI에게 붙여넣어 주세요."));
    assertTrue(AiAsk.FAILED_MESSAGE.contains("복사"));
    assertEquals("Gemini · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.GEMINI));
    assertEquals("ChatGPT · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.OPENAI));
    assertEquals("Deepgram · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.DEEPGRAM));
    assertEquals("Groq · 내 AI에게 부탁하기", AiAsk.dialogTitle(EngineSettings.GROQ));
    assertEquals(AiAsk.TITLE, AiAsk.dialogTitle(""));
    assertFalse(AiAsk.HINT.trim().isEmpty());
    assertFalse(AiAsk.CLIP_LABEL.trim().isEmpty());
  }
}

package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class CopyCheckTest {
  static final String GEMINI = "AIza" + "a".repeat(35);
  static final String GROQ = "gsk_" + "b".repeat(40);
  static final String OPENAI = "sk-" + "c".repeat(40);
  static final String DEEPGRAM = "0123456789abcdef0123456789abcdef01234567";

  @Test
  public void detectsPrefixedKeys() {
    assertEquals("gemini", CopyCheck.detect("  " + GEMINI + " \n", ""));
    assertEquals("groq", CopyCheck.detect(GROQ, "gemini"));
    assertEquals("openai", CopyCheck.detect(OPENAI, ""));
    assertTrue(CopyCheck.looksLikeKey(GEMINI));
    assertTrue(CopyCheck.looksLikeKey(OPENAI));
  }

  @Test
  public void deepgramBareHexOnlyWhileItsGuideIsActive() {
    assertEquals("", CopyCheck.detect(DEEPGRAM, ""));
    assertEquals("", CopyCheck.detect(DEEPGRAM, "gemini"));
    assertEquals("deepgram", CopyCheck.detect(DEEPGRAM, "deepgram"));
    // Too short or with spaces is not a key.
    assertEquals("", CopyCheck.detect("abcd1234", "deepgram"));
    assertEquals("", CopyCheck.detect("0123456789abcdef 0123456789abcdef", "deepgram"));
  }

  @Test
  public void rejectsProseAndShortStrings() {
    assertEquals("", CopyCheck.detect(null, ""));
    assertEquals("", CopyCheck.detect("", ""));
    assertEquals("", CopyCheck.detect("AIza short", ""));
    assertEquals("", CopyCheck.detect("AIza1234", ""));
    assertEquals("", CopyCheck.detect("https://aistudio.google.com/apikey", ""));
    assertEquals("", CopyCheck.detect("여보세요 나는 키 복사했어요 정말로 길게 쓰는 문장입니다", ""));
  }

  @Test
  public void masksAndFingerprints() {
    assertEquals("AIzaaa…aaaa", CopyCheck.mask(GEMINI));
    assertEquals("abc…", CopyCheck.mask("abc"));
    assertEquals("", CopyCheck.mask(""));
    String fp = CopyCheck.fingerprint(GEMINI);
    assertEquals(16, fp.length());
    assertEquals(fp, CopyCheck.fingerprint(" " + GEMINI + " "));
    assertNotEquals(fp, CopyCheck.fingerprint(OPENAI));
    assertEquals("AIza", CopyCheck.prefix("gemini"));
    assertEquals("gsk_", CopyCheck.prefix("groq"));
    assertEquals("sk-", CopyCheck.prefix("openai"));
    assertEquals("", CopyCheck.prefix("deepgram"));
  }
}

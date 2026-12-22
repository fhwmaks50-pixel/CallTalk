package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class RulesTest {
  String hash = "a".repeat(64);

  @Test
  public void match() {
    assertTrue(Rules.verified("a", "a", 10, 10, hash, hash));
  }

  @Test
  public void mismatch() {
    assertFalse(Rules.verified("a", "b", 10, 10, hash, hash));
    assertFalse(Rules.verified("a", "a", 10, 9, hash, hash));
  }

  @Test
  public void collision() {
    assertFalse(Rules.verified("a", "a", 10, 10, hash, "b".repeat(64)));
    assertFalse(Rules.verified("a", "a", 10, 10, hash, ""));
  }

  @Test
  public void delay() {
    assertFalse(Rules.due(2, 7, 1, 604800000));
    assertTrue(Rules.due(2, 7, 1, 604800001));
  }

  @Test
  public void policy() {
    assertFalse(Rules.due(0, 7, 1, 999999999));
    assertTrue(Rules.due(1, 7, 1, 1));
    assertFalse(Rules.due(1, 7, 0, 2));
  }

  @Test
  public void speech() {
    assertFalse(Rules.eligible(0, 2, 3, true));
    assertFalse(Rules.eligible(2, 1, 3, true));
    assertFalse(Rules.eligible(1, 2, 3, false));
    assertTrue(Rules.eligible(1, 2, 3, true));
  }

  @Test
  public void excerpt() {
    assertTrue(Rules.excerpt("가".repeat(100) + "예약 확인", "예약").contains("예약"));
  }
}

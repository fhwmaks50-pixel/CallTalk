package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class PartnerQueryTest {
  @Test
  public void parsesLeadingAtTokenAndKeyword() {
    PartnerQuery pq = PartnerQuery.parse("@민수 병원");
    assertEquals("민수", pq.partner);
    assertEquals("병원", pq.term);
    assertTrue(pq.hasPartner());
    assertTrue(pq.hasTerm());
  }

  @Test
  public void heartEmojiNameAndEmptyTrailingKeyword() {
    PartnerQuery pq = PartnerQuery.parse("@민수❤️");
    assertEquals("민수❤️", pq.partner);
    assertEquals("", pq.term);
    assertTrue(pq.hasPartner());
    assertFalse(pq.hasTerm());

    PartnerQuery spaced = PartnerQuery.parse("  @민수❤️   ");
    assertEquals("민수❤️", spaced.partner);
    assertEquals("", spaced.term);

    PartnerQuery multi = PartnerQuery.parse("@민수❤️  병원 예약");
    assertEquals("민수❤️", multi.partner);
    assertEquals("병원 예약", multi.term);
  }

  @Test
  public void stripsCallPrefixFromTheToken() {
    PartnerQuery pq = PartnerQuery.parse("@통화사장님 발주");
    assertEquals("통화사장님", pq.partner);
    assertEquals("발주", pq.term);
    // Only the first @token is the filter; anything after it is the search keyword.
    PartnerQuery after = PartnerQuery.parse("@통화 사장님");
    assertEquals("통화", after.partner);
    assertEquals("사장님", after.term);
  }

  @Test
  public void plainTextAndBareAtSign() {
    PartnerQuery plain = PartnerQuery.parse("병원 예약");
    assertEquals("", plain.partner);
    assertEquals("병원 예약", plain.term);
    assertFalse(plain.hasPartner());

    PartnerQuery bare = PartnerQuery.parse("@");
    assertEquals("", bare.partner);
    assertEquals("", bare.term);

    PartnerQuery atSpace = PartnerQuery.parse("@   병원");
    assertEquals("", atSpace.partner);
    assertEquals("병원", atSpace.term);

    PartnerQuery middle = PartnerQuery.parse("병원 @민수");
    assertEquals("", middle.partner);
    assertEquals("병원 @민수", middle.term);

    PartnerQuery empty = PartnerQuery.parse(null);
    assertEquals("", empty.partner);
    assertEquals("", empty.term);
  }

  @Test
  public void matchesPartnerByContains() {
    assertTrue(PartnerQuery.matches("민수", "민수❤️", "통화 민수❤️ 251221_2200.m4a.txt"));
    assertTrue(PartnerQuery.matches("김대표", "김대표님", "통화 김대표님 251221.m4a.txt"));
    assertTrue(PartnerQuery.matches("사장", "사장님", "x"));
    assertTrue(PartnerQuery.matches("", "아무나", "아무 파일"));
    assertFalse(PartnerQuery.matches("엄마", "민수❤️", "통화 민수❤️ 251221_2200.m4a.txt"));
    assertEquals("@민수❤️ · 3건  ·  전체 보기 ✕", PartnerQuery.chipText("민수❤️", 3));
  }
}

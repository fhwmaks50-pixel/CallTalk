package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.Arrays;
import org.junit.Test;

public class DialTargetTest {
  @Test
  public void extractsKoreanMobileAndLandlineNumbers() {
    assertEquals("01012345678", DialTarget.extract("010-1234-5678"));
    assertEquals("01012345678", DialTarget.extract("01012345678"));
    assertEquals("01012345678", DialTarget.extract("통화 녹음 민수 010-1234-5678"));
    assertEquals("021234567", DialTarget.extract("02-123-4567"));
    assertEquals("0311234567", DialTarget.extract("031.123.4567"));
    assertEquals("01012345678", DialTarget.extract("+82 10-1234-5678"));
    assertEquals("01012345678", DialTarget.extract("+82-10-1234-5678"));
  }

  @Test
  public void extractsRepresentativeNumbersAndInternationalNumbers() {
    assertEquals("15881234", DialTarget.extract("고객센터 1588-1234"));
    assertEquals("15771234", DialTarget.extract("1577-1234"));
    assertEquals("16001234", DialTarget.extract("1600 1234"));
    assertEquals("18991234", DialTarget.extract("1899-1234"));
    assertEquals("+14155551234", DialTarget.extract("US +1 415-555-1234"));
    assertEquals("tel:+14155551234", DialTarget.uri("+1 415-555-1234"));
  }

  @Test
  public void ignoresDatesAndTimesInRecordingNames() {
    assertEquals("", DialTarget.extract("통화 녹음 민수❤️_241031_172354"));
    assertEquals("", DialTarget.extract("통화 녹음 홍길동_261221_213023"));
    assertEquals("", DialTarget.extract("2026-12-22 10:38"));
    assertEquals("", DialTarget.extract(""));
    assertEquals("", DialTarget.extract(null));
    assertEquals("", DialTarget.extract("예약 확인"));
  }

  @Test
  public void normalizeAndUriKeepDigitsOnly() {
    assertEquals("01012345678", DialTarget.normalize("010-1234-5678"));
    assertEquals("01012345678", DialTarget.normalize("+82 10 1234 5678"));
    assertEquals("01012345678", DialTarget.normalize("+82 010-1234-5678"));
    assertEquals("", DialTarget.normalize("1234"));
    assertEquals("", DialTarget.normalize("12345678901234567"));
    assertEquals("", DialTarget.normalize(null));
    assertEquals("tel:01012345678", DialTarget.uri("010-1234-5678"));
    assertEquals("", DialTarget.uri(""));
  }

  @Test
  public void normalizeDropsExtensionsAndKeepsOtherCountryPlus() {
    assertEquals("021234567", DialTarget.normalize("02-123-4567 ext. 101"));
    assertEquals("021234567", DialTarget.normalize("02-123-4567 (내선 101)"));
    assertEquals("01012345678", DialTarget.normalize("010-1234-5678x12"));
    assertEquals("01012345678", DialTarget.normalize("010-1234-5678, 010-9999-8888"));
    assertEquals("+14155551234", DialTarget.normalize("+1 415-555-1234"));
    assertEquals("+442079460958", DialTarget.normalize("+44 20 7946 0958"));
    assertEquals("15881234", DialTarget.normalize("1588-1234"));
    assertEquals("", DialTarget.normalize("1588"));
  }

  @Test
  public void likeWildcardsAreEscaped() {
    assertEquals("100\\% \\_ok\\\\", DialTarget.escapeLike("100% _ok\\"));
    assertEquals("홍길동", DialTarget.escapeLike("홍길동"));
    assertEquals("", DialTarget.escapeLike(null));
  }

  @Test
  public void pickPrefersMobileForOneContactAndRefusesAmbiguousNames() {
    // 같은 연락처의 유선·휴대폰: 휴대폰 우선
    assertEquals(
        "01011112222",
        DialTarget.pick(
            Arrays.asList("민수", "민수"),
            Arrays.asList("021234567", "01011112222"),
            Arrays.asList(false, true)));
    // 같은 연락처 번호 하나만 있으면 그 번호
    assertEquals(
        "021234567",
        DialTarget.pick(Arrays.asList("가게"), Arrays.asList("021234567"), Arrays.asList(false)));
    // 서로 다른 이름이 같은 이름으로 부분 일치하면 잘못 걸지 않도록 빈 값
    assertEquals(
        "",
        DialTarget.pick(
            Arrays.asList("홍길동", "홍길동 친구"),
            Arrays.asList("01011112222", "01033334444"),
            Arrays.asList(true, true)));
    assertEquals("", DialTarget.pick(null, Arrays.asList(), Arrays.asList()));
  }
}

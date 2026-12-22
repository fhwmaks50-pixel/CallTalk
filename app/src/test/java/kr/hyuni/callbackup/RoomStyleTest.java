package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class RoomStyleTest {
  static double lum(int c) {
    double r = ((c >> 16) & 255) / 255.0, g = ((c >> 8) & 255) / 255.0, b = (c & 255) / 255.0;
    double rr = r <= 0.04045 ? r / 12.92 : Math.pow((r + 0.055) / 1.055, 2.4);
    double gg = g <= 0.04045 ? g / 12.92 : Math.pow((g + 0.055) / 1.055, 2.4);
    double bb = b <= 0.04045 ? b / 12.92 : Math.pow((b + 0.055) / 1.055, 2.4);
    return 0.2126 * rr + 0.7152 * gg + 0.0722 * bb;
  }

  static double contrast(int a, int b) {
    double la = lum(a), lb = lum(b);
    return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
  }

  @Test
  public void wallpaperPresetsIncludeDeepDarkOption() {
    assertEquals(
        RoomBackgrounds.NAMES.length, RoomBackgrounds.PRESETS.length);
    assertEquals("다크", RoomBackgrounds.NAMES[RoomBackgrounds.DARK_INDEX]);
    int dark = RoomBackgrounds.PRESETS[RoomBackgrounds.DARK_INDEX];
    assertEquals(RoomBackgrounds.DARK, dark);
    // 짙은 차콜(#121417)이라야 어두운 방으로 인식된다.
    assertTrue(RoomBackgrounds.dark(dark));
    assertTrue((dark & 255) < 48 && ((dark >> 8) & 255) < 48 && ((dark >> 16) & 255) < 48);
    RoomStyle ds = RoomStyle.of(dark, false);
    assertTrue(ds.dark);
    // 다른 프리셋(하늘·크림·연핑크·민트·라벤더)은 모두 밝은 방이다.
    for (int i = 0; i < RoomBackgrounds.PRESETS.length; i++) {
      if (i == RoomBackgrounds.DARK_INDEX) continue;
      assertFalse(RoomBackgrounds.NAMES[i], RoomBackgrounds.dark(RoomBackgrounds.PRESETS[i]));
      assertFalse(RoomBackgrounds.NAMES[i], RoomStyle.of(RoomBackgrounds.PRESETS[i], false).dark);
    }
  }

  @Test
  public void legacyDarkPresetMapsToNewDark() {
    assertTrue(RoomBackgrounds.dark(RoomBackgrounds.LEGACY_DARK));
    assertEquals(RoomBackgrounds.DARK, RoomBackgrounds.normalizeColor(RoomBackgrounds.LEGACY_DARK));
    assertEquals(
        RoomBackgrounds.PRESETS[0], RoomBackgrounds.normalizeColor(RoomBackgrounds.PRESETS[0]));
    // 사진 배경은 다크 배경색이어도 사진용 라이트 스타일을 유지한다(사진 위 흰 헤더막).
    assertFalse(RoomStyle.of(RoomBackgrounds.DARK, true).dark);
  }

  @Test
  public void darkRoomKeepsBubblesAndChromeReadable() {
    RoomStyle s = RoomStyle.of(RoomBackgrounds.DARK, false);
    assertTrue(s.dark);
    // 내 말풍선(따뜻한 노랑 + 짙은 글자) · 상대 말풍선(뜬 차콜 + 밝은 글자)
    assertTrue(contrast(s.myText, s.myBubble) >= 4.5);
    assertTrue(contrast(s.otherText, s.otherBubble) >= 4.5);
    assertTrue(s.myBubble != s.otherBubble);
    // 상대 말풍선·재생바·배지가 배경보다 살짝 밝아 "떠 있는" 느낌
    assertTrue(contrast(s.otherBubble, s.bg) >= 1.25);
    assertTrue(contrast(s.playerBar, s.bg) >= 1.1);
    assertTrue(contrast(s.badgeBg, s.bg) >= 1.25);
    // 이름·시간·헤더·상태바·재생바
    assertTrue(contrast(s.speaker, s.bg) >= 4.5);
    assertTrue(contrast(s.stamp, s.bg) >= 4.5);
    assertTrue(contrast(s.headerText, s.headerBar) >= 4.5);
    assertTrue(contrast(s.badgeText, s.badgeBg) >= 4.5);
    assertTrue(contrast(s.playerText, s.playerBar) >= 4.5);
    // 편집 패널·버튼
    assertTrue(contrast(s.editorText, s.editorPanel) >= 4.5);
    assertTrue(contrast(s.editorText, s.editorField) >= 4.5);
    assertTrue(contrast(s.editorHint, s.editorField) >= 3.5);
    assertTrue(contrast(s.chipText, s.chipBg) >= 4.5);
    assertTrue(contrast(s.chipOnText, s.chipOnBg) >= 4.5);
    assertTrue(contrast(s.flipText, s.flipBg) >= 4.5);
    assertTrue(contrast(s.editBannerText, s.editBannerBg) >= 4.5);
    // 검색어 강조: 내 말풍선(어두운 글자)과 상대 말풍선(밝은 글자) 각각에 맞는 색
    assertTrue(contrast(s.myText, s.highlightMine) >= 4.5);
    assertTrue(contrast(s.myText, s.highlightMineCur) >= 4.5);
    assertTrue(contrast(s.otherText, s.highlightOther) >= 4.5);
    assertTrue(contrast(s.otherText, s.highlightOtherCur) >= 4.5);
    // 서로 다른 테마와 구분되는 짙은 바탕, 상대 말풍선은 배경보다 살짝 밝게 떠 있다.
    assertTrue(lum(s.bg) < 0.05);
    assertTrue(lum(s.otherBubble) > lum(s.bg));
  }

  @Test
  public void lightRoomKeepsExistingReadableColors() {
    RoomStyle s = RoomStyle.of(RoomBackgrounds.DEFAULT, false);
    assertFalse(s.dark);
    assertEquals(0xfffee500, s.myBubble);
    assertEquals(0xffffffff, s.otherBubble);
    assertTrue(contrast(s.myText, s.myBubble) >= 4.5);
    assertTrue(contrast(s.otherText, s.otherBubble) >= 4.5);
    assertTrue(contrast(s.speaker, s.bg) >= 4.5);
    assertTrue(contrast(s.stamp, s.bg) >= 4.5);
    assertTrue(contrast(s.badgeText, s.badgeBg) >= 4.5);
    assertTrue(contrast(s.playerText, s.playerBar) >= 4.5);
    assertTrue(contrast(s.editorText, s.editorField) >= 4.5);
    assertTrue(contrast(s.editorHint, s.editorField) >= 3.5);
    assertTrue(contrast(s.chipText, s.chipBg) >= 4.5);
    assertTrue(contrast(s.chipOnText, s.chipOnBg) >= 4.5);
    assertTrue(contrast(s.myText, s.highlightMine) >= 4.5);
    assertTrue(contrast(s.otherText, s.highlightOther) >= 4.5);
    assertTrue(contrast(s.myText, s.highlightMineCur) >= 4.5);
    assertTrue(contrast(s.otherText, s.highlightOtherCur) >= 4.5);
    assertTrue(contrast(s.flipText, s.flipBg) >= 4.5);
    assertTrue(contrast(s.editBannerText, s.editBannerBg) >= 4.5);
    // 라이트/사진 배경에서는 헤더가 투명(또는 흰 막)이라 글자가 방 배경과 대비돼야 한다.
    assertTrue(contrast(s.headerText, s.bg) >= 4.5);
  }

  @Test
  public void darkRoomDiffersFromLightRoomOnEverySurface() {
    RoomStyle d = RoomStyle.of(RoomBackgrounds.DARK, false);
    RoomStyle l = RoomStyle.of(RoomBackgrounds.DEFAULT, false);
    assertNotEquals(d.bg, l.bg);
    assertNotEquals(d.otherBubble, l.otherBubble);
    assertNotEquals(d.otherText, l.otherText);
    assertNotEquals(d.stamp, l.stamp);
    assertNotEquals(d.headerText, l.headerText);
    assertNotEquals(d.playerBar, l.playerBar);
    assertNotEquals(d.editorPanel, l.editorPanel);
    assertNotEquals(d.editorField, l.editorField);
    assertNotEquals(d.badgeBg, l.badgeBg);
    assertTrue(lum(d.bg) < lum(l.bg));
    assertTrue(lum(d.otherBubble) < lum(l.otherBubble));
  }
}

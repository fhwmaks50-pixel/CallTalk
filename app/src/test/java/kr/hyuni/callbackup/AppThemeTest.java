package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class AppThemeTest {
  @Test
  public void defaultsToLightAndNormalizesInput() {
    assertEquals(AppTheme.LIGHT, AppTheme.normalize(null));
    assertEquals(AppTheme.LIGHT, AppTheme.normalize(""));
    assertEquals(AppTheme.LIGHT, AppTheme.normalize("unknown-theme"));
    assertEquals(AppTheme.MINT, AppTheme.normalize("  MINT "));
    assertEquals(AppTheme.PINK, AppTheme.normalize("pink"));
    assertEquals("light", AppTheme.of(null).key);
    assertEquals("라이트", AppTheme.name(null));
  }

  @Test
  public void sixThemesHaveDistinctNamesAndKeys() {
    assertEquals(6, AppTheme.KEYS.length);
    assertEquals(AppTheme.KEYS.length, AppTheme.NAMES.length);
    Set<String> keys = new HashSet<>();
    Set<String> names = new HashSet<>();
    Set<Integer> dots = new HashSet<>();
    for (int i = 0; i < AppTheme.KEYS.length; i++) {
      String key = AppTheme.keyAt(i);
      assertTrue(keys.add(key));
      assertEquals(key, AppTheme.KEYS[i]);
      AppTheme.Palette p = AppTheme.of(key);
      assertTrue(names.add(p.name));
      assertEquals(key, p.key);
      assertFalse(p.name.isEmpty());
      assertTrue(dots.add(p.dot));
      assertEquals(i, AppTheme.indexOf(key));
    }
    assertEquals("light", AppTheme.keyAt(0));
    assertEquals("라이트", AppTheme.name("light"));
    assertEquals(AppTheme.LIGHT, AppTheme.keyAt(-1));
    assertEquals(AppTheme.LIGHT, AppTheme.keyAt(99));
    assertTrue(AppTheme.NAMES[0].length() > 0);
  }

  @Test
  public void darkThemeIsDarkAndLightIsNot() {
    assertTrue(AppTheme.of(AppTheme.DARK).dark);
    assertFalse(AppTheme.of(AppTheme.LIGHT).dark);
    assertFalse(AppTheme.of(AppTheme.MINT).dark);
    assertFalse(AppTheme.of(AppTheme.PINK).dark);
    assertFalse(AppTheme.of(AppTheme.LAVENDER).dark);
    assertFalse(AppTheme.of(AppTheme.BUTTER).dark);
    int lightLum = AppTheme.of(AppTheme.LIGHT).bg & 0xffffff;
    int darkLum = AppTheme.of(AppTheme.DARK).bg & 0xffffff;
    assertTrue(lightLum > darkLum);
    assertNotEquals(AppTheme.of(AppTheme.LIGHT).sheetBg, AppTheme.of(AppTheme.DARK).sheetBg);
  }

  @Test
  public void paletteColorsAreUsableAcrossSurfaces() {
    for (String key : AppTheme.KEYS) {
      AppTheme.Palette p = AppTheme.of(key);
      assertTrue(p.bg != p.ink);
      assertTrue(p.surface != p.ink);
      assertTrue(p.heroBg != p.heroText);
      assertTrue(p.heroSub != p.heroBg);
      assertTrue(p.accent != p.ink || p.onAccent != p.ink);
      assertEquals(p.surfaceAlt, p.field);
      assertEquals(p.surfaceAlt, p.pillGray);
      assertEquals(p.surfaceAlt, p.section);
      // v2.11: 헤더·상태바는 바깥 배경과 구분되는 테마 고유 색을 쓴다.
      assertNotEquals(p.topBar, p.bg);
      assertEquals(p.topBar, p.statusBar);
      assertEquals(p.bg, p.paper);
      assertEquals(p.bg, p.navBar);
      assertEquals(p.surface, p.sheetBg);
      assertTrue(p.cardBorder != p.surface);
      assertTrue(p.cardBorder != p.bg);
      assertTrue(p.ink == p.ink);
      assertTrue(p.hairline != p.surface);
      assertTrue(p.dotRing != p.dot);
    }
    // Pastel backgrounds differ from each other and from plain light.
    AppTheme.Palette light = AppTheme.of(AppTheme.LIGHT);
    assertNotEquals(light.paper, AppTheme.of(AppTheme.MINT).paper);
    assertNotEquals(
        AppTheme.of(AppTheme.PINK).paper, AppTheme.of(AppTheme.LAVENDER).paper);
    assertNotEquals(
        AppTheme.of(AppTheme.LAVENDER).paper, AppTheme.of(AppTheme.BUTTER).paper);
  }

  @Test
  public void allSixThemesAreVisiblyDistinct() {
    // 바깥 배경 · 상단 헤더 · 카드 표면 · 카드 테두리 · 강조색 · 테마 점이 6종 모두 서로 달라야
    // "테마를 바꿨는데 거의 똑같다"는 문제가 다시 생기지 않는다.
    int n = AppTheme.KEYS.length;
    Set<Integer> bgs = new HashSet<>(), bars = new HashSet<>(), surfaces = new HashSet<>();
    Set<Integer> borders = new HashSet<>(), pastelAccents = new HashSet<>(), dots = new HashSet<>();
    int lightAccent = AppTheme.of(AppTheme.LIGHT).accent;
    for (String key : AppTheme.KEYS) {
      AppTheme.Palette p = AppTheme.of(key);
      assertTrue(key + " bg", bgs.add(p.bg));
      assertTrue(key + " topBar", bars.add(p.topBar));
      assertTrue(key + " surface", surfaces.add(p.surface));
      assertTrue(key + " cardBorder", borders.add(p.cardBorder));
      if (!AppTheme.LIGHT.equals(key) && !AppTheme.DARK.equals(key)) {
        assertTrue(key + " accent", pastelAccents.add(p.accent));
        assertNotEquals(key + " accent vs light", lightAccent, p.accent);
      }
      assertTrue(key + " dot", dots.add(p.dot));
      // 같은 테마 안에서도 바깥 배경과 카드가 다른 색이어야 카드가 떠 보인다.
      assertNotEquals(key + " bg vs surface", p.bg, p.surface);
    }
    assertEquals(n, bgs.size());
    assertEquals(n, bars.size());
    assertEquals(n, surfaces.size());
    assertEquals(n, borders.size());
    assertEquals(4, pastelAccents.size());
    assertEquals(n, dots.size());
  }

  @Test
  public void switchColorsAreCrispInEveryTheme() {
    // v2.13: 다크 카드 위에서 꺼짐 스위치가 거의 안 보이던 문제 수정.
    // 트랙·썸 색은 모두 불투명하고, 꺼짐 트랙은 카드 표면보다 또렷하며, 썸은 트랙 위에서 구분돼야 한다.
    for (String key : AppTheme.KEYS) {
      AppTheme.Palette p = AppTheme.of(key);
      assertEquals(key + " thumbOn alpha", 0xff, (p.switchThumb >>> 24) & 0xff);
      assertEquals(key + " thumbOff alpha", 0xff, (p.switchThumbOff >>> 24) & 0xff);
      assertEquals(key + " trackOn alpha", 0xff, (p.switchTrackOn >>> 24) & 0xff);
      assertEquals(key + " trackOff alpha", 0xff, (p.switchTrackOff >>> 24) & 0xff);
      // 꺼짐 트랙은 카드(surface) 위에서 충분히 보이고, 꺼짐 썸은 그 트랙 위에서 또렷하다.
      assertTrue(key + " off track vs surface", contrast(p.switchTrackOff, p.surface) >= 2.0);
      assertTrue(key + " off thumb vs track", contrast(p.switchThumbOff, p.switchTrackOff) >= 2.0);
      // 켜짐: 진한 트랙 위의 썸과, 카드 위의 켜짐 트랙 모두 또렷하다.
      assertTrue(key + " on thumb vs track", contrast(p.switchThumb, p.switchTrackOn) >= 3.0);
      assertTrue(key + " on track vs surface", contrast(p.switchTrackOn, p.surface) >= 3.0);
      // 꺼짐 트랙이 카드 색과 같아지지 않는다.
      assertNotEquals(key + " off track", p.surface, p.switchTrackOff);
      if (p.dark) {
        assertEquals(key + " off thumb", 0xffe2e8f0, p.switchThumbOff);
        assertEquals(key + " off track", 0xff475569, p.switchTrackOff);
        assertEquals(key + " on thumb", 0xff191f28, p.switchThumb);
        assertEquals(key + " on track", 0xfffee500, p.switchTrackOn);
        // 다크에서는 꺼짐 썸이 어두운 카드 위에서도 밝게 보인다.
        assertTrue(key + " off thumb vs surface", contrast(p.switchThumbOff, p.surface) >= 3.0);
      } else {
        assertEquals(key + " off thumb", 0xffffffff, p.switchThumbOff);
        assertEquals(key + " on thumb", 0xffffffff, p.switchThumb);
        assertEquals(key + " off track", 0xff94a3b8, p.switchTrackOff);
        assertEquals(key + " on track", p.heroBg, p.switchTrackOn);
      }
    }
  }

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
  public void keyControlsMeetContrastInEveryTheme() {
    for (String key : AppTheme.KEYS) {
      AppTheme.Palette p = AppTheme.of(key);
      // AI 검색 시간 배지(액센트 위 onAccent) · 본문 글자 · 자동 백업 스위치
      assertTrue(key + " badge", contrast(p.onAccent, p.accent) >= 4.5);
      assertTrue(key + " text", contrast(p.ink, p.surface) >= 4.5);
      assertTrue(key + " text on bg", contrast(p.ink, p.bg) >= 4.5);
      assertTrue(key + " sub on bg", contrast(p.sub, p.bg) >= 4.5);
      assertTrue(key + " sub on surface", contrast(p.sub, p.surface) >= 4.5);
      assertTrue(key + " sub on field", contrast(p.sub, p.field) >= 4.0);
      assertTrue(key + " primary button", contrast(p.ink, p.accentSoft) >= 4.5);
      assertTrue(key + " switch thumb", contrast(p.switchThumb, p.switchTrackOn) >= 3.0);
      assertTrue(key + " switch track", contrast(p.switchTrackOff, p.surface) >= 1.3);
      assertTrue(key + " hero text", contrast(p.heroText, p.heroBg) >= 4.5);
      assertTrue(key + " hero sub", contrast(p.heroSub, p.heroBg) >= 3.0);
      // 카드·입력칸·테두리가 바깥 배경/카드와 구분되는 정도
      assertTrue(key + " surface vs bg", contrast(p.surface, p.bg) >= 1.05);
      assertTrue(key + " field vs surface", contrast(p.field, p.surface) >= 1.08);
      assertTrue(key + " border vs surface", contrast(p.cardBorder, p.surface) >= 1.3);
      assertTrue(key + " border vs bg", contrast(p.cardBorder, p.bg) >= 1.2);
      // 선택된 라디오 표시: 다크에서는 액센트, 나머지는 heroBg
      int radioOn = p.dark ? p.accent : p.heroBg;
      assertTrue(key + " radio", contrast(radioOn, p.surface) >= 3.0);
    }
  }
}

package kr.hyuni.callbackup;

import android.content.SharedPreferences;
import java.util.Locale;

// 앱 테마(라이트·다크·파스텔 4종) 팔레트. 순수 자바라 단위 테스트로 바로 검증한다.
// 통화방별 배경화면·사진(RoomBackgrounds/RoomStyle)과는 완전히 별개로 동작한다.
//
// v2.11: 테마마다 바깥 배경(bg)·상단 헤더(topBar)·카드(surface+cardBorder)·토글 스위치까지
// 고유 색을 갖도록 팔레트를 재정리했다. 예전에는 파스텔 4종 모두 바깥 배경이 흰색에 가깝고
// 카드가 순백색이라 서로 거의 구분되지 않았다.
final class AppTheme {
  static final String PREF = "appTheme";
  static final String LIGHT = "light",
      DARK = "dark",
      MINT = "mint",
      PINK = "pink",
      LAVENDER = "lavender",
      BUTTER = "butter";
  static final String[] KEYS = {LIGHT, DARK, MINT, PINK, LAVENDER, BUTTER};
  static final String[] NAMES = {
    "라이트", "다크", "파스텔 민트", "파스텔 핑크", "파스텔 라벤더", "파스텔 버터"
  };

  static final class Palette {
    String key = LIGHT, name = NAMES[0];
    boolean dark;
    int bg, paper, surface, surfaceAlt, cardBorder, ink, sub, divider, hairline, skeleton;
    int accent, accentSoft, onAccent, section;
    int heroBg, heroText, heroSub;
    int topBar, statusBar, navBar, navActiveBg, navActiveText;
    int sheetBg, handle, chevron, pillMint, pillRed, pillGray, field;
    int dot, dotRing, lockTint;
    int switchThumb, switchThumbOff, switchTrackOn, switchTrackOff;
    // 연결된 엔진 카드의 은은한 소프트 광택(Shimmer)에 쓰는 색.
    int glow, borderA, borderB;
  }

  static int mix(int a, int b, float t) {
    float k = Math.max(0f, Math.min(1f, t));
    int aa = Math.round(((a >> 24) & 255) * (1 - k) + ((b >> 24) & 255) * k);
    int rr = Math.round(((a >> 16) & 255) * (1 - k) + ((b >> 16) & 255) * k);
    int gg = Math.round(((a >> 8) & 255) * (1 - k) + ((b >> 8) & 255) * k);
    int bb = Math.round((a & 255) * (1 - k) + (b & 255) * k);
    return (aa << 24) | (rr << 16) | (gg << 8) | bb;
  }

  private static Palette make(
      String key,
      String name,
      boolean dark,
      int bg,
      int topBar,
      int surface,
      int surfaceAlt,
      int cardBorder,
      int ink,
      int sub,
      int divider,
      int accent,
      int accentSoft,
      int onAccent,
      int heroBg,
      int heroText,
      int heroSub,
      int navActiveBg,
      int navActiveText,
      int pillMint,
      int pillRed,
      int dot,
      int dotRing,
      int lockTint) {
    Palette p = new Palette();
    p.key = key;
    p.name = name;
    p.dark = dark;
    p.bg = bg;
    p.paper = bg;
    p.topBar = topBar;
    p.statusBar = topBar;
    p.navBar = bg;
    p.surface = surface;
    p.surfaceAlt = surfaceAlt;
    p.cardBorder = cardBorder;
    p.ink = ink;
    p.sub = sub;
    p.divider = divider;
    p.hairline = mix(divider, surface, 0.25f);
    p.skeleton = mix(surfaceAlt, sub, 0.28f);
    p.accent = accent;
    p.accentSoft = accentSoft;
    p.onAccent = onAccent;
    p.section = surfaceAlt;
    p.heroBg = heroBg;
    p.heroText = heroText;
    p.heroSub = heroSub;
    p.navActiveBg = navActiveBg;
    p.navActiveText = navActiveText;
    p.sheetBg = surface;
    p.handle = mix(sub, surface, 0.7f);
    p.chevron = mix(sub, surface, 0.52f);
    p.pillMint = pillMint;
    p.pillRed = pillRed;
    p.pillGray = surfaceAlt;
    p.field = surfaceAlt;
    p.dot = dot;
    p.dotRing = dotRing;
    p.lockTint = lockTint;
    // Switch (v2.13): 6개 테마 모두 꺼짐/켜짐이 카드 위에서 또렷이 보이도록 고정 대비 색을 쓴다.
    // - 다크: 꺼짐 썸 #E2E8F0 · 꺼짐 트랙 #475569 · 켜짐 썸 #191F28 · 켜짐 트랙 밝은 accent(#FEE500).
    // - 라이트·파스텔: 썸 흰색 · 꺼짐 트랙 슬레이트 #94A3B8 · 켜짐 트랙 깊은 heroBg.
    //   (예전처럼 mix(sub, surface, 0.5)로 흐린 트랙을 만들지 않는다. 다크에서 거의 안 보였음.)
    p.switchThumb = dark ? 0xff191f28 : 0xffffffff;
    p.switchThumbOff = dark ? 0xffe2e8f0 : 0xffffffff;
    p.switchTrackOn = dark ? accent : heroBg;
    p.switchTrackOff = dark ? 0xff475569 : 0xff94a3b8;
    // Soft ambient glow / border sheen for connected engine cards (very low alpha, wide fade).
    p.glow = mix(dark ? 0xffffffff : accent, surface, dark ? 0f : 0.15f);
    p.borderA = mix(divider, accent, 0.55f);
    p.borderB = mix(divider, accent, 0.95f);
    return p;
  }

  // 바깥 배경(창·스크롤·목록) · 상단 헤더 · 카드(표면·테두리) · 잉크/보조글자 · 테마 고유 강조색
  private static final Palette LIGHT_PALETTE =
      make(
          LIGHT, NAMES[0], false,
          0xfff4f6f9, // bg (깨끗한 밝은 회백색)
          0xffffffff, // topBar
          0xffffffff, // surface
          0xffe9eef3, // surfaceAlt
          0xffccd4de, // cardBorder
          0xff191f28, // ink
          0xff5a6675, // sub
          0xffe1e6ec, // divider
          0xfffee500, // accent
          0xfffff3b0, // accentSoft
          0xff191f28, // onAccent
          0xff0f3d3d, 0xffffffff, 0xff9fe8cf, // hero
          0xff0f3d3d, 0xffffffff, // navActive
          0xffdff5ea, 0xfffde4df, // pillMint, pillRed
          0xffffffff, 0xff9aa4b0, 0x99f2f4f6); // dot, dotRing, lockTint

  private static final Palette DARK_PALETTE =
      make(
          DARK, NAMES[1], true,
          0xff0e1114, // bg (짙은 검정)
          0xff161a1f, // topBar
          0xff1c2127, // surface (차콜 카드)
          0xff252b33, // surfaceAlt
          0xff343c46, // cardBorder
          0xfff2f4f6, // ink
          0xffa4adb8, // sub
          0xff2e353e, // divider
          0xfffee500, // accent
          0xff2c6654, // accentSoft
          0xff191f28, // onAccent
          0xff1b3530, 0xfff2f4f6, 0xff94f1cd, // hero
          0xfffee500, 0xff191f28, // navActive
          0xff1f473a, 0xff5a2a26, // pillMint, pillRed
          0xff3b424a, 0xff94f1cd, 0xcc15181c); // dot, dotRing, lockTint

  private static final Palette MINT_PALETTE =
      make(
          MINT, NAMES[2], false,
          0xffd8f1e5, // bg (뚜렷한 소프트 민트)
          0xffc6ead9, // topBar
          0xfff2fbf7, // surface (연민트 카드)
          0xffddf3e9, // surfaceAlt
          0xffa7dcc4, // cardBorder
          0xff123328, // ink
          0xff456a5d, // sub
          0xffb8dfce, // divider
          0xff8debc8, // accent
          0xffacedd7, // accentSoft
          0xff0f3a2e, // onAccent
          0xff145a45, 0xffffffff, 0xffa7f0d6, // hero
          0xff145a45, 0xffffffff, // navActive
          0xffbfefdb, 0xfffbdfd8, // pillMint, pillRed
          0xff7ce3bf, 0xff2e9c78, 0x99e3f7ee); // dot, dotRing, lockTint

  private static final Palette PINK_PALETTE =
      make(
          PINK, NAMES[3], false,
          0xfffbe0ec, // bg (뚜렷한 소프트 핑크)
          0xfff8cfe2, // topBar
          0xfffff3f8, // surface (연핑크 카드)
          0xfffad9e8, // surfaceAlt
          0xffedb0cc, // cardBorder
          0xff3b1c2c, // ink
          0xff7e4f66, // sub
          0xfff0bfd5, // divider
          0xfff58bb3, // accent
          0xfff9bbd4, // accentSoft
          0xff3a1023, // onAccent
          0xff79264f, 0xffffffff, 0xfff7b5d0, // hero
          0xff79264f, 0xffffffff, // navActive
          0xfff8cbdd, 0xfffbd6d2, // pillMint, pillRed
          0xfff58bb3, 0xffbd4a79, 0x99fdf0f6); // dot, dotRing, lockTint

  private static final Palette LAVENDER_PALETTE =
      make(
          LAVENDER, NAMES[4], false,
          0xffe7e0fb, // bg (뚜렷한 소프트 라벤더)
          0xffd9cff7, // topBar
          0xfff6f3ff, // surface (연라벤더 카드)
          0xffece5fc, // surfaceAlt
          0xffc7b8ee, // cardBorder
          0xff281f45, // ink
          0xff5c5087, // sub
          0xffd0c2eb, // divider
          0xffb39bef, // accent
          0xffd4c7f7, // accentSoft
          0xff22143f, // onAccent
          0xff4a348a, 0xffffffff, 0xffd7cafb, // hero
          0xff4a348a, 0xffffffff, // navActive
          0xffdfd4fb, 0xfff6d8e0, // pillMint, pillRed
          0xffb39bef, 0xff7758c2, 0x99f3effd); // dot, dotRing, lockTint

  private static final Palette BUTTER_PALETTE =
      make(
          BUTTER, NAMES[5], false,
          0xfff9edc2, // bg (뚜렷한 따뜻한 버터)
          0xfff4e19b, // topBar
          0xfffffbec, // surface (연버터 카드)
          0xfff7eac3, // surfaceAlt
          0xffe3c972, // cardBorder
          0xff3a2f0e, // ink
          0xff75642f, // sub
          0xffe5d193, // divider
          0xfff4cc3f, // accent
          0xfff7dc7e, // accentSoft
          0xff3a2b04, // onAccent
          0xff6c5512, 0xffffffff, 0xfff8e39a, // hero
          0xff6c5512, 0xffffffff, // navActive
          0xfff3e2a4, 0xfff9d9cd, // pillMint, pillRed
          0xfff4cc3f, 0xffac8a1d, 0x99faf2d3); // dot, dotRing, lockTint

  static String normalize(String key) {
    if (key == null) return LIGHT;
    String k = key.trim().toLowerCase(Locale.ROOT);
    for (String valid : KEYS) if (valid.equals(k)) return k;
    return LIGHT;
  }

  static int indexOf(String key) {
    String k = normalize(key);
    for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(k)) return i;
    return 0;
  }

  static String keyAt(int index) {
    if (index < 0 || index >= KEYS.length) return LIGHT;
    return KEYS[index];
  }

  static String name(String key) {
    return of(key).name;
  }

  static Palette of(String key) {
    switch (normalize(key)) {
      case DARK:
        return DARK_PALETTE;
      case MINT:
        return MINT_PALETTE;
      case PINK:
        return PINK_PALETTE;
      case LAVENDER:
        return LAVENDER_PALETTE;
      case BUTTER:
        return BUTTER_PALETTE;
      case LIGHT:
      default:
        return LIGHT_PALETTE;
    }
  }

  static Palette load(SharedPreferences p) {
    if (p == null) return LIGHT_PALETTE;
    return of(p.getString(PREF, LIGHT));
  }

  static void save(SharedPreferences p, String key) {
    if (p == null) return;
    p.edit().putString(PREF, normalize(key)).apply();
  }
}

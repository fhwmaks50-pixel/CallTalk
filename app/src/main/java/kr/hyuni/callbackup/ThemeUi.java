package kr.hyuni.callbackup;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.view.Window;
import android.widget.Switch;

// 앱 테마(AppTheme.Palette)를 위젯·시스템 바에 일관되게 적용하는 안드로이드 쪽 도우미.
// 색 계산 자체는 AppTheme(순수 자바)에 두고, 여기서는 View/Window에 칠하기만 한다.
final class ThemeUi {
  private ThemeUi() {}

  // 모든 Switch(밀어서 전화 걸기·녹음 폴더 자동 찾기·AI 맥락 교정·엔진 사용 등)가
  // 활성 테마의 색을 쓰게 맞춘다.
  //
  // v2.13: 프레임워크 기본 Material Switch 트랙·썸은 알파(꺼짐 30%·켜짐 50%)가 미리 섞인
  // 드로어블이라 setTrackTintList(SRC_IN)만으로는 다크 카드 위에서 꺼짐 스위치가 거의 보이지
  // 않았다. 그래서 트랙·썸을 테마 색(ColorStateList)으로 직접 그려 넣어 6개 테마 모두
  // 꺼짐(밝은 썸 + 또렷한 회색 트랙)과 켜짐(진한 액센트 트랙)이 한눈에 구분되게 한다.
  static void tintSwitch(Switch sw, AppTheme.Palette p) {
    if (sw == null || p == null) return;
    float density = sw.getResources().getDisplayMetrics().density;

    int thumbSize = Math.max(1, Math.round(26 * density));
    int trackHeight = Math.max(1, Math.round(18 * density));
    int insetH = Math.max(1, Math.round(3 * density));
    int insetV = Math.max(1, Math.round((26 - 18) / 2f * density));
    int trackWidth = Math.max(1, Math.round(52 * density));

    ColorStateList thumbColors =
        new ColorStateList(
            new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
            new int[] {p.switchThumb, p.switchThumbOff});
    GradientDrawable thumb = new GradientDrawable();
    thumb.setShape(GradientDrawable.OVAL);
    thumb.setColor(thumbColors);
    thumb.setSize(thumbSize, thumbSize);
    // 흰 썸이 흰 카드·파스텔 카드 위에 놓여도 가장자리가 또렷하도록 얇은 테두리를 두른다.
    thumb.setStroke(Math.max(1, Math.round(density)), p.cardBorder);

    ColorStateList trackColors =
        new ColorStateList(
            new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
            new int[] {p.switchTrackOn, p.switchTrackOff});
    GradientDrawable track = new GradientDrawable();
    track.setShape(GradientDrawable.RECTANGLE);
    track.setCornerRadius(trackHeight / 2f);
    track.setColor(trackColors);
    track.setSize(trackWidth, trackHeight);
    // Switch 가 트랙 드로어블에 스위치 영역 전체 크기를 주므로, 안쪽 여백으로 알약 트랙을 가운데 둔다.
    InsetDrawable insetTrack = new InsetDrawable(track, insetH, insetV, insetH, insetV);

    sw.setThumbDrawable(thumb);
    sw.setTrackDrawable(insetTrack);
    int[] state = sw.getDrawableState();
    thumb.setState(state);
    track.setState(state);
    sw.requestLayout();
    sw.invalidate();
  }

  // 상태바·내비게이션 바 배경색과 아이콘 밝기를 테마에 맞춘다(다크=밝은 아이콘, 라이트/파스텔=어두운 아이콘).
  @SuppressWarnings("deprecation")
  static void systemBars(Window w, AppTheme.Palette p) {
    if (w == null || p == null) return;
    w.setStatusBarColor(p.statusBar);
    w.setNavigationBarColor(p.navBar);
    View decor = w.getDecorView();
    if (decor == null) return;
    int flags = decor.getSystemUiVisibility();
    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    if (!p.dark) {
      flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
      flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    }
    decor.setSystemUiVisibility(flags);
  }
}

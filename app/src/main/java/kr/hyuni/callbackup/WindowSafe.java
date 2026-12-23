package kr.hyuni.callbackup;

import android.app.Activity;
import android.annotation.TargetApi;
import android.graphics.Insets;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.WindowInsets;

// v1.0.2: 윈도우 기준 안전 인셋(상태바·내비게이션 바·디스플레이 컷아웃)을 읽는 공용 헬퍼.
//
// android.R.id.content 에 동적으로 붙는 뷰(root·스포트라이트 오버레이)은 붙은 시점에 인셋이
// 아직 전달되지 않아 getSystemWindowInsetTop() 이 0 으로 오거나 getRootWindowInsets() 가
// null 인 경우가 있다(실기기 캡처: 1/9 상단 바가 상태바 뒤로 잘림).
// 그래서 API 30+ 의 statusBars | navigationBars | displayCutout 인셋을 읽고, 값이 없으면
// status_bar_height / navigation_bar_height 시스템 리소스로 보정한다.
// 이 값은 '윈도우 절대 좌표' 기준이므로, 실제 패딩은 TutorialLayout.localInset /
// localEndInset 으로 각 뷰의 창 내 위치를 빼서 중복 패딩이 없게 적용한다.
final class WindowSafe {
  private WindowSafe() {}

  // [left, top, right, bottom] (px, 윈도우 기준)
  static int[] insetsFrom(WindowInsets wi, Activity a) {
    int left = 0, top = 0, right = 0, bottom = 0;
    if (wi != null) {
      try {
        if (Build.VERSION.SDK_INT >= 30) {
          int[] v = insets30(wi);
          left = v[0];
          top = v[1];
          right = v[2];
          bottom = v[3];
        } else {
          left = wi.getSystemWindowInsetLeft();
          top = wi.getSystemWindowInsetTop();
          right = wi.getSystemWindowInsetRight();
          bottom = wi.getSystemWindowInsetBottom();
          if (Build.VERSION.SDK_INT >= 28) {
            DisplayCutout dc = wi.getDisplayCutout();
            if (dc != null) {
              left = Math.max(left, dc.getSafeInsetLeft());
              top = Math.max(top, dc.getSafeInsetTop());
              right = Math.max(right, dc.getSafeInsetRight());
              bottom = Math.max(bottom, dc.getSafeInsetBottom());
            }
          }
        }
      } catch (Exception ignored) {
      }
    }
    if (top <= 0) top = dimen(a, "status_bar_height");
    if (bottom <= 0) bottom = dimen(a, "navigation_bar_height");
    return new int[] {
      Math.max(0, left), Math.max(0, top), Math.max(0, right), Math.max(0, bottom)
    };
  }

  @TargetApi(30)
  static int[] insets30(WindowInsets wi) {
    Insets t =
        wi.getInsets(
            WindowInsets.Type.statusBars()
                | WindowInsets.Type.navigationBars()
                | WindowInsets.Type.displayCutout());
    return new int[] {t.left, t.top, t.right, t.bottom};
  }

  static int dimen(Activity a, String name) {
    if (a == null) return 0;
    try {
      int id = a.getResources().getIdentifier(name, "dimen", "android");
      return id > 0 ? a.getResources().getDimensionPixelSize(id) : 0;
    } catch (Exception e) {
      return 0;
    }
  }
}

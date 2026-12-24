package kr.hyuni.callbackup;

import android.app.Dialog;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.util.*;

// v1.2.0: 마인드맵 전체화면 보기.
// v1.2.1: AlertDialog 의 wrap_content 창 때문에 가로 전체화면이 화면 절반만 차고 오른쪽 '닫기'가
// 잘리던 문제를 고쳤다. 일반 Dialog + MATCH_PARENT 창 + 테마 배경 + 엣지투엣지(인셋은 버튼 줄에서 회피).
// - 열 때 가로 화면(센서 가로)으로 전환하고, 닫을 때(버튼·뒤로가기·onDismiss) 진입 전 방향으로 되돌린다.
// - 전체화면 안에서도 같은 MindmapView(패닝·핀치 줌·↺ 맞춤·가지 탭 팝업)를 크게 쓴다.
// - 오른쪽 위 '닫기'(X 아이콘) 버튼과 뒤로가기로 닫힌다.
final class MindmapFullscreen {
  static Dialog dialog;
  static MindmapView mapView;

  private MindmapFullscreen() {}

  static void show(RoomActivity room, String root, List<String> branches) {
    if (room == null || room.isFinishing() || room.isDestroyed()) return;
    dismiss();
    final RoomActivity owner = room;
    final int oldOrientation = room.getRequestedOrientation();
    try {
      room.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    } catch (Exception ignored) {
    }
    AppTheme.Palette theme = AppTheme.load(room.getSharedPreferences("vault", 0));
    FrameLayout frame = new FrameLayout(room);
    frame.setBackgroundColor(theme.bg);
    final MindmapView map = new MindmapView(room, theme);
    map.setFullscreenMode(true, MindmapFullscreen::dismiss);
    map.set(root, branches);
    mapView = map;
    frame.addView(map, new FrameLayout.LayoutParams(-1, -1));

    final boolean[] restored = {false};
    final Dialog d = new Dialog(room, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
    d.setContentView(frame, new FrameLayout.LayoutParams(-1, -1));
    d.setCanceledOnTouchOutside(false);
    d.setOnCancelListener(x -> restore(owner, oldOrientation, restored));
    d.setOnDismissListener(
        x -> {
          restore(owner, oldOrientation, restored);
          if (dialog == d) {
            dialog = null;
            mapView = null;
          }
        });
    dialog = d;
    try {
      prepareWindowBeforeShow(d);
      d.show();
      applyFullscreenWindow(d, theme);
    } catch (Exception e) {
      try {
        d.dismiss();
      } catch (Exception ignored) {
      }
      restore(owner, oldOrientation, restored);
      dialog = null;
      mapView = null;
    }
  }

  // show() 전에 창 속성을 먼저 잡아 둔다(decor 가 만들어질 때 엣지투엣지·컷아웃 모드가 반영되게).
  private static void prepareWindowBeforeShow(Dialog d) {
    Window w = d.getWindow();
    if (w == null) return;
    w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
    if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
    if (Build.VERSION.SDK_INT >= 28) {
      WindowManager.LayoutParams lp = w.getAttributes();
      lp.layoutInDisplayCutoutMode =
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
      w.setAttributes(lp);
    }
  }

  // 창을 화면 100%로 강제하고(가로 전체화면), 시스템 바·컷아웃 뒤까지 배경을 채운 뒤 인셋은
  // MindmapView 의 버튼 줄 마진으로 피한다('닫기'가 화면 오른쪽 밖으로 잘리지 않게).
  private static void applyFullscreenWindow(Dialog d, AppTheme.Palette theme) {
    Window w = d.getWindow();
    if (w == null) return;
    w.setBackgroundDrawable(new ColorDrawable(theme.bg));
    w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
    w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
    if (Build.VERSION.SDK_INT >= 30) {
      w.setDecorFitsSystemWindows(false);
      w.setStatusBarColor(Color.TRANSPARENT);
      w.setNavigationBarColor(Color.TRANSPARENT);
      if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
      try {
        WindowInsetsController c = w.getInsetsController();
        if (c != null) {
          c.setSystemBarsBehavior(
              WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
          c.hide(WindowInsets.Type.statusBars());
        }
      } catch (Exception ignored) {
      }
    } else {
      w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
      View decor = w.getDecorView();
      decor.setSystemUiVisibility(
          View.SYSTEM_UI_FLAG_LAYOUT_STABLE
              | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
              | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
    if (Build.VERSION.SDK_INT >= 28) {
      WindowManager.LayoutParams lp = w.getAttributes();
      lp.layoutInDisplayCutoutMode =
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
      w.setAttributes(lp);
    }
    View decor = w.getDecorView();
    decor.setBackgroundColor(theme.bg);
    decor.requestApplyInsets();
  }

  private static void restore(RoomActivity room, int oldOrientation, boolean[] restored) {
    if (restored[0]) return;
    restored[0] = true;
    try {
      if (room != null
          && !room.isFinishing()
          && !room.isDestroyed()
          && !room.isChangingConfigurations())
        room.setRequestedOrientation(oldOrientation);
    } catch (Exception ignored) {
    }
  }

  // 닫기 버튼·뒤로가기·Activity 종료에서 안전하게 닫는다(방향 복구는 onDismiss에서 처리).
  static void dismiss() {
    Dialog d = dialog;
    if (d != null) {
      try {
        if (d.isShowing()) d.dismiss();
      } catch (Exception ignored) {
      }
    }
    dialog = null;
    mapView = null;
  }

  // 가로↔세로 회전 뒤 전체화면 지도가 새 화면 크기에 맞게 다시 들어오도록 한다.
  static void refitIfShowing() {
    final MindmapView v = mapView;
    final Dialog d = dialog;
    if (v == null || d == null || !d.isShowing()) return;
    v.requestFit();
  }

  static boolean showing() {
    return dialog != null && dialog.isShowing();
  }
}

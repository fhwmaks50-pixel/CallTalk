package kr.hyuni.callbackup;

import android.app.AlertDialog;
import android.content.pm.ActivityInfo;
import android.widget.FrameLayout;
import java.util.*;

// v1.2.0: 마인드맵 전체화면 보기.
// - 열 때 가로 화면(센서 가로)으로 전환하고, 닫을 때(버튼·뒤로가기·onDismiss) 진입 전 방향으로 되돌린다.
// - 전체화면 안에서도 같은 MindmapView(패닝·핀치 줌·↺ 맞춤·가지 탭 팝업)를 크게 쓴다.
// - 오른쪽 위 '닫기'(X 벡터 아이콘) 버튼과 뒤로가기로 닫힌다.
final class MindmapFullscreen {
  static AlertDialog dialog;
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
    AlertDialog d =
        new AlertDialog.Builder(room, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            .setView(frame)
            .setOnCancelListener(x -> restore(owner, oldOrientation, restored))
            .create();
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
      d.show();
    } catch (Exception e) {
      restore(owner, oldOrientation, restored);
      dialog = null;
      mapView = null;
    }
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
    AlertDialog d = dialog;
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
    final AlertDialog d = dialog;
    if (v == null || d == null || !d.isShowing()) return;
    v.requestFit();
  }

  static boolean showing() {
    return dialog != null && dialog.isShowing();
  }
}

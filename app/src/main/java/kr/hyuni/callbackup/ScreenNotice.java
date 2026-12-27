package kr.hyuni.callbackup;

import android.app.Activity;
import android.view.*;
import android.widget.*;

final class ScreenNotice {
  static boolean important(String text) {
    return text != null && text.matches("(?s).*(실패|오류|없|않|필요|해 주세요|보류|확인|취소|충돌|한도|바뀌|권한|보존|보관|누락|안 돼|못|먼저|중단|다시|건너|사라|부분 전사|대기|연결|유지).*");
  }

  static void show(Activity screen, String message) {
    if (!important(message)) return;
    screen.runOnUiThread(() -> {
      if (screen.isFinishing() || screen.isDestroyed()) return;
      ViewGroup root = screen.findViewById(android.R.id.content);
      if (!(root instanceof FrameLayout)) return;
      View previous = root.findViewWithTag(ScreenNotice.class);
      if (previous != null) root.removeView(previous);
      TextView notice = new TextView(screen);
      notice.setTag(ScreenNotice.class);
      notice.setText(message);
      notice.setTextSize(15);
      notice.setTextColor(0xffffffff);
      notice.setBackgroundColor(0xff27323a);
      int pad = (int) (14 * screen.getResources().getDisplayMetrics().density);
      notice.setPadding(pad, pad, pad, pad);
      notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
      lp.setMargins(pad, pad, pad, pad * 5);
      root.addView(notice, lp);
      notice.setOnClickListener(view -> root.removeView(view));
      notice.postDelayed(() -> root.removeView(notice), 6500);
    });
  }
}

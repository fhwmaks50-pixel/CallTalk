package kr.hyuni.callbackup;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.text.*;
import android.text.style.ImageSpan;
import android.widget.*;

// AI가 추천한 이름 옆에 붙는 작은 머리 아이콘(ai_badge.png)을 목록·대화방·시트에 그린다.
// - 흰 배경을 지운 투명 PNG라 다크·라이트·파스텔 어디서나 흰 테두리 없이 선명하다.
// - 이름 바로 옆(4dp 간격)에 14~15dp 크기로 붙인다.
final class AiBadge {
  static final int ROW_DP = 15;
  static final int TITLE_DP = 15;
  static final int SPEAKER_DP = 14;
  static final int SHEET_DP = 16;
  static final int GAP_DP = 4;
  static final String DESC = "AI 추천 이름";

  private AiBadge() {}

  // 4dp 간격으로 이름 옆에 붙는 ImageView. 크기·간격은 부모가 LayoutParams로 준다.
  static ImageView view(Activity a) {
    ImageView iv = new ImageView(a);
    iv.setImageResource(R.drawable.ai_badge);
    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
    iv.setAdjustViewBounds(false);
    iv.setContentDescription(DESC);
    return iv;
  }

  // TextView 왼쪽에 붙는 작은 아이콘(알약 강조용).
  static void attachStart(TextView target, int sizeDp, int gapDp) {
    if (target == null) return;
    Drawable d =
        target
            .getResources()
            .getDrawable(R.drawable.ai_badge, target.getContext().getTheme())
            .mutate();
    int size = dp(target.getContext(), sizeDp);
    d.setBounds(0, 0, size, size);
    target.setCompoundDrawablesRelative(d, null, null, null);
    target.setCompoundDrawablePadding(dp(target.getContext(), gapDp));
  }

  // 대화방 상단 제목: "이름 [AI아이콘]\n날짜". AI 추천 이름일 때만 이름 바로 뒤에 아이콘을 붙인다.
  static CharSequence titleWithBadge(
      Activity a, String name, String sub, boolean ai, int sizeDp) {
    String first = name == null ? "" : name;
    String second = sub == null ? "" : sub;
    if (!ai) return second.isEmpty() ? first : first + "\n" + second;
    SpannableStringBuilder sb = new SpannableStringBuilder(first);
    sb.append(" ");
    int start = sb.length();
    sb.append("\u00A0"); // 줄바꿈 없이 아이콘 자리를 차지하는 공백
    Drawable d =
        a.getResources().getDrawable(R.drawable.ai_badge, a.getTheme()).mutate();
    int size = dp(a, sizeDp);
    d.setBounds(0, 0, size, size);
    sb.setSpan(
        new CenterImageSpan(d),
        start,
        start + 1,
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    if (!second.isEmpty()) sb.append("\n").append(second);
    return sb;
  }

  private static int dp(android.content.Context c, int n) {
    return Math.round(n * c.getResources().getDisplayMetrics().density);
  }

  // 글자 줄 한가운데에 아이콘을 맞추는 ImageSpan(기본 정렬은 베이스라인이라 살짝 내려가 보인다).
  private static final class CenterImageSpan extends ImageSpan {
    CenterImageSpan(Drawable d) {
      super(d, ImageSpan.ALIGN_BASELINE);
    }

    @Override
    public void draw(
        Canvas canvas,
        CharSequence text,
        int start,
        int end,
        float x,
        int top,
        int y,
        int bottom,
        Paint paint) {
      Drawable d = getDrawable();
      if (d == null) return;
      canvas.save();
      int transY = top + (bottom - top - d.getBounds().bottom) / 2;
      canvas.translate(x, transY);
      d.draw(canvas);
      canvas.restore();
    }
  }
}

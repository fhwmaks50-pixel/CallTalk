package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.Locale;

// Floating key-guide card (SYSTEM_ALERT_WINDOW, no AccessibilityService): a compact draggable
// light card that sits over the browser with 2-3 short steps while the user creates an API key.
// Returning to the app also inspects the clipboard and offers a one-tap save (never silently).
final class KeyOverlay {
  static final int REQ = 4321;
  static final String PREF_ENGINE = "guideEngine", PREF_AT = "guideAt", PREF_CLIP = "clipOffered";
  private static View overlayView;
  private static WindowManager overlayManager;
  private static boolean prompting;

  static void open(Activity a, String engine) {
    if (a == null || engine == null) return;
    a.getSharedPreferences("vault", 0)
        .edit()
        .putString(PREF_ENGINE, engine)
        .putLong(PREF_AT, System.currentTimeMillis())
        .apply();
    if (Settings.canDrawOverlays(a)) {
      showOverlay(a, engine);
      AiSettingsPanel.openSite(a, engine);
    } else {
      Sheet s =
          Sheet.open(
              a,
              "키 발급 안내 카드",
              "브라우저 위에 짧은 단계를 띄워 둘까요? \"다른 앱 위에 표시\"를 허용하면 발급 페이지 위에서 단계를 볼 수 있어요.");
      s.row(
          "안내 카드 켜고 열기",
          "다른 앱 위에 표시 권한이 필요해요",
          null,
          0,
          () -> {
            try {
              a.startActivityForResult(
                  new Intent(
                      Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                      Uri.parse("package:" + a.getPackageName())),
                  REQ);
            } catch (Exception e) {
              AiSettingsPanel.openSite(a, engine);
            }
          });
      s.row("그냥 브라우저 열기", "안내 카드 없이 바로 열어요", null, 0, () -> AiSettingsPanel.openSite(a, engine));
    }
  }

  static void afterOverlayResult(Activity a, int request) {
    if (request != REQ || a == null) return;
    String engine = a.getSharedPreferences("vault", 0).getString(PREF_ENGINE, "");
    if (engine.isEmpty()) return;
    if (Settings.canDrawOverlays(a)) showOverlay(a, engine);
    AiSettingsPanel.openSite(a, engine);
  }

  static String steps(String engine) {
    if (EngineSettings.GEMINI.equals(engine))
      return "1. Google AI Studio에 로그인\n2. Create API key를 누르기\n3. 키를 복사해서 녹음업톡으로 돌아오기";
    if (EngineSettings.GROQ.equals(engine))
      return "1. Groq Console에 로그인\n2. Create API Key를 누르기\n3. 키를 복사해서 녹음업톡으로 돌아오기";
    if (EngineSettings.DEEPGRAM.equals(engine))
      return "1. Deepgram Console에 로그인\n2. API Keys에서 Create Key\n3. 키를 복사해서 녹음업톡으로 돌아오기";
    return "1. OpenAI API Keys에 로그인\n2. Create new secret key를 누르기\n3. 키를 복사해서 녹음업톡으로 돌아오기";
  }

  static void showOverlay(Context context, String engine) {
    close();
    try {
      final Context c = context.getApplicationContext();
      WindowManager wm = c.getSystemService(WindowManager.class);
      if (wm == null) return;
      float d = c.getResources().getDisplayMetrics().density;

      LinearLayout card = new LinearLayout(c);
      card.setOrientation(LinearLayout.VERTICAL);
      card.setPadding((int) (16 * d), (int) (14 * d), (int) (16 * d), (int) (12 * d));
      GradientDrawable bg = new GradientDrawable();
      bg.setColor(0xffffffff);
      bg.setCornerRadius(18 * d);
      bg.setStroke(Math.max(1, (int) d), 0xffe4e8ec);
      card.setBackground(bg);
      card.setElevation(10 * d);

      TextView title = new TextView(c);
      title.setText(EngineSettings.name(engine) + " 키 발급");
      title.setTextSize(16);
      title.setTextColor(0xff191f28);
      title.setTypeface(Typeface.DEFAULT_BOLD);
      card.addView(title);

      TextView body = new TextView(c);
      body.setText(steps(engine));
      body.setTextSize(13);
      body.setTextColor(0xff4e5968);
      body.setLineSpacing((int) (3 * d), 1f);
      LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
      bl.topMargin = (int) (8 * d);
      card.addView(body, bl);

      LinearLayout buttons = new LinearLayout(c);
      buttons.setOrientation(LinearLayout.HORIZONTAL);
      buttons.setGravity(Gravity.CENTER_VERTICAL);
      LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
      rowLp.topMargin = (int) (12 * d);

      TextView back = new TextView(c);
      back.setText("복사했어요 · 앱으로 돌아가기");
      back.setTextSize(13);
      back.setTypeface(Typeface.DEFAULT_BOLD);
      back.setTextColor(0xff191f28);
      back.setGravity(Gravity.CENTER);
      back.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
      GradientDrawable yellow = new GradientDrawable();
      yellow.setColor(0xfffee504);
      yellow.setCornerRadius(14 * d);
      back.setBackground(yellow);
      back.setOnClickListener(
          v -> {
            close();
            try {
              c.startActivity(
                  new Intent(c, InboxActivity.class)
                      .addFlags(
                          Intent.FLAG_ACTIVITY_NEW_TASK
                              | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                              | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } catch (Exception ignored) {
            }
          });
      buttons.addView(back, new LinearLayout.LayoutParams(0, -2, 1));

      TextView closeBtn = new TextView(c);
      closeBtn.setText("닫기");
      closeBtn.setTextSize(13);
      closeBtn.setTextColor(0xff6b7684);
      closeBtn.setGravity(Gravity.CENTER);
      closeBtn.setPadding((int) (12 * d), (int) (10 * d), (int) (4 * d), (int) (10 * d));
      closeBtn.setOnClickListener(v -> close());
      LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
      cl.leftMargin = (int) (8 * d);
      buttons.addView(closeBtn, cl);
      card.addView(buttons, rowLp);

      final WindowManager.LayoutParams lp =
          new WindowManager.LayoutParams(
              (int) Math.min(c.getResources().getDisplayMetrics().widthPixels * 0.86, 320 * d),
              WindowManager.LayoutParams.WRAP_CONTENT,
              Build.VERSION.SDK_INT >= 26
                  ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                  : WindowManager.LayoutParams.TYPE_PHONE,
              WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                  | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
              PixelFormat.TRANSLUCENT);
      lp.gravity = Gravity.TOP | Gravity.START;
      lp.x = (int) (20 * d);
      lp.y = (int) (140 * d);

      // Drag anywhere on the card (buttons still receive their own taps).
      card.setOnTouchListener(
          new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
              switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                  downX = e.getRawX();
                  downY = e.getRawY();
                  startX = lp.x;
                  startY = lp.y;
                  return true;
                case MotionEvent.ACTION_MOVE:
                  lp.x = startX + (int) (e.getRawX() - downX);
                  lp.y = Math.max(0, startY + (int) (e.getRawY() - downY));
                  try {
                    wm.updateViewLayout(card, lp);
                  } catch (Exception ignored) {
                  }
                  return true;
                default:
                  return false;
              }
            }
          });

      wm.addView(card, lp);
      overlayView = card;
      overlayManager = wm;
    } catch (Exception ignored) {
    }
  }

  static void close() {
    if (overlayView != null && overlayManager != null) {
      try {
        overlayManager.removeView(overlayView);
      } catch (Exception ignored) {
      }
    }
    overlayView = null;
    overlayManager = null;
  }

  // Called from onResume(): looks at the clipboard and offers a one-tap save when it matches an
  // engine key and the user recently opened that engine's guide.
  static void offerClipboardKey(Activity a) {
    if (a == null || prompting) return;
    try {
      SharedPreferences sp = a.getSharedPreferences("vault", 0);
      long at = sp.getLong(PREF_AT, 0);
      if (at <= 0 || System.currentTimeMillis() - at > 30 * 60 * 1000L) return;
      String expecting = sp.getString(PREF_ENGINE, "");
      ClipboardManager cm = a.getSystemService(ClipboardManager.class);
      if (cm == null || !cm.hasPrimaryClip()) return;
      ClipData clip = cm.getPrimaryClip();
      if (clip == null || clip.getItemCount() == 0) return;
      CharSequence seq = clip.getItemAt(0).coerceToText(a);
      if (seq == null) return;
      String text = seq.toString().trim();
      String engine = CopyCheck.detect(text, expecting);
      if (engine.isEmpty()) return;
      if (text.equals(AiKeys.get(new Vault(a), engine))) return;
      String tag = CopyCheck.fingerprint(text);
      if (tag.equals(sp.getString(PREF_CLIP, ""))) return;
      sp.edit().putString(PREF_CLIP, tag).apply();
      // 플로팅 안내 카드가 앱 위에 떠 있으면 키 등록 시트를 가리므로 먼저 닫는다.
      KeyGuide.closeOverlay();
      prompting = true;
      final Sheet s =
          Sheet.open(
              a,
              "이 키로 등록할까요?",
              EngineSettings.name(engine) + " 키로 보여요 · " + CopyCheck.mask(text));
      s.dialog.setOnDismissListener(d -> prompting = false);
      s.row(
          "등록하기",
          EngineSettings.name(engine) + " 키를 이 기기에 암호화해 저장하고 사용으로 켜요",
          EngineSettings.badge(engine),
          Sheet.MINT,
          () -> {
            boolean ok = AiKeys.save(new Vault(a), engine, text);
            Toast.makeText(
                    a,
                    ok ? EngineSettings.name(engine) + " 키를 저장했어요" : "암호화 저장에 실패했어요",
                    Toast.LENGTH_LONG)
                .show();
            if (ok) {
              AiKeys.setOn(new Vault(a), engine, true);
              if (a instanceof MainActivity) ((MainActivity) a).rebuild();
            }
          });
      s.row("아니요", "저장하지 않아요", null, 0, null);
    } catch (Exception ignored) {
    }
  }
}

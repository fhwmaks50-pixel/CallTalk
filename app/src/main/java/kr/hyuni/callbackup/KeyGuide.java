package kr.hyuni.callbackup;

import android.app.Activity;
import android.content.*;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import androidx.browser.customtabs.CustomTabsIntent;

// 「단계별로 도와주기」: Chrome Custom Tabs 로 발급 페이지를 열고, 내비게이션처럼
// 다음에 누를 버튼을 SYSTEM_ALERT_WINDOW 플로팅 카드에 한 줄씩 안내한다.
// Custom Tabs 내용은 읽을 수 없으므로 단계 전진은 사용자가 다음/건너뜀/종료로 직접 한다.
final class KeyGuide {
  static final int REQ = 4322;

  static String[] steps(String engine) {
    if (EngineSettings.GEMINI.equals(engine))
      return new String[] {
        "1단계 · Google 계정으로 로그인해 주세요 (이미 로그인돼 있으면 넘어가요)",
        "2단계 · 화면의 ‘API 키 만들기’(Create API key) 버튼을 눌러 주세요",
        "3단계 · 새 프로젝트로 만들기나 기존 프로젝트 선택 중 하나를 눌러 주세요",
        "4단계 · 만들어진 ‘AIza…’ 키를 복사 버튼으로 복사해 주세요",
        "5단계 · 녹음업톡으로 돌아오면 복사한 키로 등록할지 물어봐요"
      };
    if (EngineSettings.GROQ.equals(engine))
      return new String[] {
        "1단계 · Groq Console에 로그인해 주세요",
        "2단계 · 왼쪽 메뉴의 API Keys로 들어가 주세요",
        "3단계 · ‘Create API Key’를 누르고 이름을 적은 뒤 만들기",
        "4단계 · 화면에 나온 ‘gsk_…’ 키를 복사해 주세요",
        "5단계 · 녹음업톡으로 돌아오면 복사한 키로 등록할지 물어봐요"
      };
    if (EngineSettings.DEEPGRAM.equals(engine))
      return new String[] {
        "1단계 · Deepgram Console에 로그인해 주세요",
        "2단계 · 왼쪽 메뉴의 API Keys로 들어가 주세요",
        "3단계 · ‘Create a New API Key’를 누르고 권한을 확인한 뒤 만들기",
        "4단계 · 화면에 나온 키를 복사해 주세요 (다시 보여 주지 않을 수 있어요)",
        "5단계 · 녹음업톡으로 돌아오면 복사한 키로 등록할지 물어봐요"
      };
    return new String[] {
      "1단계 · OpenAI Platform에 로그인해 주세요",
      "2단계 · API keys 메뉴에서 ‘Create new secret key’를 눌러 주세요",
      "3단계 · 이름을 적고 만들기를 눌러 주세요 (결제 정보가 필요할 수 있어요)",
      "4단계 · 화면에 나온 ‘sk-…’ 키를 복사해 주세요",
      "5단계 · 녹음업톡으로 돌아오면 복사한 키로 등록할지 물어봐요"
    };
  }

  static int count(String engine) {
    return steps(engine).length;
  }

  static int nextStep(int index, int total) {
    if (total <= 0) return 0;
    return Math.min(Math.max(0, index + 1), total - 1);
  }

  static int skipStep(int index, int total) {
    if (total <= 0) return 0;
    return Math.min(Math.max(0, index + 1), total - 1);
  }

  static String nextLabel(int index, int total) {
    return index >= total - 1 ? "완료 · 앱으로" : "다음";
  }

  static String title(String engine, int index, int total) {
    return EngineSettings.name(engine) + " 키 발급 안내  " + (index + 1) + "/" + total;
  }

  static void remember(Activity a, String engine) {
    try {
      a.getSharedPreferences("vault", 0)
          .edit()
          .putString(KeyOverlay.PREF_ENGINE, engine)
          .putLong(KeyOverlay.PREF_AT, System.currentTimeMillis())
          .apply();
    } catch (Exception ignored) {
    }
  }

  // Chrome Custom Tabs 로 발급 페이지를 연다 (WebView 는 Google 로그인을 막으므로 쓰지 않는다).
  static void openSite(Activity a, String engine) {
    if (a == null || engine == null) return;
    remember(a, engine);
    String url = EngineSettings.site(engine);
    if (url == null || url.isEmpty()) return;
    try {
      CustomTabsIntent intent = new CustomTabsIntent.Builder().setShowTitle(true).build();
      intent.launchUrl(a, Uri.parse(url));
    } catch (Exception e) {
      try {
        a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
      } catch (Exception ex) {
        Toast.makeText(a, "브라우저를 열 수 없어요", Toast.LENGTH_LONG).show();
      }
    }
  }

  static void open(Activity a, String engine) {
    if (a == null || engine == null) return;
    remember(a, engine);
    if (Settings.canDrawOverlays(a)) {
      showOverlay(a, engine, 0);
      openSite(a, engine);
      return;
    }
    Sheet s =
        Sheet.open(
            a,
            EngineSettings.name(engine) + " 키, 단계별로 도와드려요",
            "브라우저 위에 다음에 누를 버튼을 한 줄씩 띄워 드려요. ‘다른 앱 위에 표시’를 허용하면 발급 페이지 위에서 안내 카드를 볼 수 있어요.");
    s.row(
        "권한 허용하고 시작",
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
            fallbackInApp(a, engine, 0);
            openSite(a, engine);
          }
        });
    s.row(
        "권한 없이 계속",
        "앱 안의 반투명 단계 카드로 안내해요",
        null,
        0,
        () -> {
          fallbackInApp(a, engine, 0);
          openSite(a, engine);
        });
  }

  static void afterPermission(Activity a, int result) {
    if (a == null) return;
    String engine;
    try {
      engine = a.getSharedPreferences("vault", 0).getString(KeyOverlay.PREF_ENGINE, "");
    } catch (Exception e) {
      return;
    }
    if (engine == null || engine.isEmpty()) return;
    remember(a, engine);
    if (Settings.canDrawOverlays(a)) showOverlay(a, engine, 0);
    else fallbackInApp(a, engine, 0);
    openSite(a, engine);
  }

  // ───────────────────────── 플로팅 내비게이션 카드 ─────────────────────────

  private static View overlayView;
  private static WindowManager overlayManager;

  static void showOverlay(Context context, String engine, int index) {
    closeOverlay();
    try {
      final Context c = context.getApplicationContext();
      WindowManager wm = c.getSystemService(WindowManager.class);
      if (wm == null) return;
      float d = c.getResources().getDisplayMetrics().density;
      final String[] list = steps(engine);
      final int total = list.length;
      final int step = Math.max(0, Math.min(index, total - 1));

      LinearLayout card = new LinearLayout(c);
      card.setOrientation(LinearLayout.VERTICAL);
      card.setPadding((int) (16 * d), (int) (13 * d), (int) (16 * d), (int) (12 * d));
      GradientDrawable bg = new GradientDrawable();
      bg.setColor(0xff10201c);
      bg.setCornerRadius(18 * d);
      bg.setStroke(Math.max(1, (int) d), 0xff2f6b58);
      card.setBackground(bg);
      card.setElevation(10 * d);

      TextView title = new TextView(c);
      title.setText(title(engine, step, total));
      title.setTextSize(14);
      title.setTextColor(0xff94f1cd);
      title.setTypeface(Typeface.DEFAULT_BOLD);
      card.addView(title);

      TextView body = new TextView(c);
      body.setText(list[step]);
      body.setTextSize(15);
      body.setTextColor(0xffffffff);
      body.setLineSpacing((int) (3 * d), 1f);
      LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
      bl.topMargin = (int) (8 * d);
      card.addView(body, bl);

      LinearLayout buttons = new LinearLayout(c);
      buttons.setOrientation(LinearLayout.HORIZONTAL);
      buttons.setGravity(Gravity.CENTER_VERTICAL);
      LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
      rowLp.topMargin = (int) (12 * d);

      TextView stop = navButton(c, d, "종료", 0xffcbd5e1, 0x00000000);
      stop.setOnClickListener(v -> closeOverlay());
      buttons.addView(stop, new LinearLayout.LayoutParams(-2, -2));

      View gap = new View(c);
      buttons.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));

      TextView skip = navButton(c, d, "건너뜀", 0xffffffff, 0xff3b4a55);
      skip.setOnClickListener(
          v -> {
            int next = skipStep(step, total);
            if (next == step && step >= total - 1) {
              closeOverlay();
            } else {
              showOverlay(c, engine, next);
            }
          });
      LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
      sl.leftMargin = (int) (6 * d);
      buttons.addView(skip, sl);

      TextView next = navButton(c, d, nextLabel(step, total), 0xff191f28, 0xfffee500);
      next.setOnClickListener(
          v -> {
            if (step >= total - 1) {
              closeOverlay();
              bringAppFront(c);
            } else {
              showOverlay(c, engine, nextStep(step, total));
            }
          });
      LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
      nl.leftMargin = (int) (6 * d);
      buttons.addView(next, nl);
      card.addView(buttons, rowLp);

      final WindowManager.LayoutParams lp =
          new WindowManager.LayoutParams(
              (int) Math.min(c.getResources().getDisplayMetrics().widthPixels * 0.9, 360 * d),
              WindowManager.LayoutParams.WRAP_CONTENT,
              Build.VERSION.SDK_INT >= 26
                  ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                  : WindowManager.LayoutParams.TYPE_PHONE,
              WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                  | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
              PixelFormat.TRANSLUCENT);
      lp.gravity = Gravity.TOP | Gravity.START;
      lp.x = (int) (18 * d);
      lp.y = (int) (120 * d);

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
      fallbackInAppIfActivity(context, engine, index);
    }
  }

  static TextView navButton(Context c, float d, String text, int color, int bgColor) {
    TextView b = new TextView(c);
    b.setText(text);
    b.setTextSize(13);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    b.setTextColor(color);
    b.setGravity(Gravity.CENTER);
    b.setPadding((int) (12 * d), (int) (9 * d), (int) (12 * d), (int) (9 * d));
    GradientDrawable g = new GradientDrawable();
    g.setColor(bgColor);
    g.setCornerRadius(12 * d);
    b.setBackground(g);
    return b;
  }

  static void closeOverlay() {
    if (overlayView != null && overlayManager != null) {
      try {
        overlayManager.removeView(overlayView);
      } catch (Exception ignored) {
      }
    }
    overlayView = null;
    overlayManager = null;
  }

  static void bringAppFront(Context c) {
    try {
      c.startActivity(
          new Intent(c, MainActivity.class)
              .addFlags(
                  Intent.FLAG_ACTIVITY_NEW_TASK
                      | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                      | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    } catch (Exception ignored) {
    }
  }

  // ───────────────────────── 오버레이 권한이 없을 때 앱 안 단계 카드 ─────────────────────────

  private static View inAppView;

  static void fallbackInAppIfActivity(Context context, String engine, int index) {
    if (context instanceof Activity) fallbackInApp((Activity) context, engine, index);
  }

  static void fallbackInApp(Activity a, String engine, int index) {
    if (a == null || a.isFinishing()) return;
    try {
      ViewGroup content = a.findViewById(android.R.id.content);
      if (content == null) return;
      if (inAppView != null && inAppView.getParent() instanceof ViewGroup)
        ((ViewGroup) inAppView.getParent()).removeView(inAppView);
      final String[] list = steps(engine);
      final int total = list.length;
      final int step = Math.max(0, Math.min(index, total - 1));
      float d = a.getResources().getDisplayMetrics().density;

      LinearLayout card = new LinearLayout(a);
      card.setOrientation(LinearLayout.VERTICAL);
      card.setPadding((int) (16 * d), (int) (12 * d), (int) (16 * d), (int) (12 * d));
      GradientDrawable bg = new GradientDrawable();
      bg.setColor(0xdd10201c); // 반투명
      bg.setCornerRadius(16 * d);
      card.setBackground(bg);

      TextView title = new TextView(a);
      title.setText(title(engine, step, total));
      title.setTextSize(13);
      title.setTextColor(0xff94f1cd);
      title.setTypeface(Typeface.DEFAULT_BOLD);
      card.addView(title);

      TextView body = new TextView(a);
      body.setText(list[step]);
      body.setTextSize(14);
      body.setTextColor(0xffffffff);
      body.setPadding(0, (int) (6 * d), 0, 0);
      card.addView(body);

      LinearLayout row = new LinearLayout(a);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
      rl.topMargin = (int) (10 * d);
      TextView stop = navButton(a, d, "종료", 0xffcbd5e1, 0x00000000);
      stop.setOnClickListener(v -> hideInApp());
      row.addView(stop, new LinearLayout.LayoutParams(-2, -2));
      View gap = new View(a);
      row.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
      TextView next = navButton(a, d, nextLabel(step, total), 0xff191f28, 0xfffee500);
      next.setOnClickListener(
          v -> {
            if (step >= total - 1) hideInApp();
            else fallbackInApp(a, engine, nextStep(step, total));
          });
      LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
      nl.leftMargin = (int) (8 * d);
      row.addView(next, nl);
      card.addView(row, rl);

      FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-1, -2);
      flp.gravity = Gravity.TOP;
      flp.setMargins((int) (14 * d), (int) (14 * d), (int) (14 * d), 0);
      content.addView(card, flp);
      inAppView = card;
    } catch (Exception ignored) {
    }
  }

  static void hideInApp() {
    if (inAppView != null && inAppView.getParent() instanceof ViewGroup)
      ((ViewGroup) inAppView.getParent()).removeView(inAppView);
    inAppView = null;
  }
}

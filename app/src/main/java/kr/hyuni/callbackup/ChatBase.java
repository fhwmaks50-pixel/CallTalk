package kr.hyuni.callbackup;

import android.app.*;
import android.content.Intent;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;

abstract class ChatBase extends Activity {
  static final int INK = 0xff20242a,
      MUTED = 0xff646d79,
      WHITE = -1,
      SKY = 0xffbacee0,
      YELLOW = 0xfffee500;
  LinearLayout page, bar, searchRow;
  AppTheme.Palette theme;
  TextView title, searchButton;
  ListView list;
  EditText query;
  final ExecutorService worker = Executors.newSingleThreadExecutor();

  Profiles profiles;

  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    theme = AppTheme.load(getSharedPreferences("vault", 0));
    profiles = new Profiles(this);
    if (saved != null) profiles.pending = saved.getString(Profiles.PENDING);
  }

  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putString(Profiles.PENDING, profiles.pending);
  }

  protected void onResume() {
    super.onResume();
    profiles.refresh();
  }

  protected void onActivityResult(int request, int result, Intent intent) {
    super.onActivityResult(request, result, intent);
    if (request == Profiles.PICK) profiles.picked(result, intent);
  }

  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == Profiles.CONTACTS) profiles.refresh();
  }

  void reloadTheme() {
    theme = AppTheme.load(getSharedPreferences("vault", 0));
  }

  int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  GradientDrawable shape(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  LinearLayout box(boolean row) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
    if (row) l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  TextView label(LinearLayout parent, String s, int size, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    parent.addView(t);
    return t;
  }

  void expand(View v) {
    v.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
  }

  TextView action(LinearLayout l, String s, String desc, Runnable r) {
    TextView t = label(l, s, 21, INK, false);
    t.setGravity(Gravity.CENTER);
    t.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(48)));
    t.setBackgroundResource(android.R.drawable.list_selector_background);
    t.setContentDescription(desc);
    t.setOnClickListener(v -> r.run());
    return t;
  }

  void init(boolean room, String name) {
    page = box(false);
    page.setBackgroundColor(room ? SKY : theme.bg);
    page.setOnApplyWindowInsetsListener(
        (v, i) -> {
          v.setPadding(
              i.getSystemWindowInsetLeft(),
              i.getSystemWindowInsetTop(),
              i.getSystemWindowInsetRight(),
              i.getSystemWindowInsetBottom());
          return i;
        });
    boolean lightBar = room || !theme.dark;
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            lightBar ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
    getWindow().setStatusBarColor(room ? SKY : theme.topBar);
    if (!room) ThemeUi.systemBars(getWindow(), theme);
    bar = box(true);
    if (!room) bar.setBackgroundColor(theme.topBar);
    bar.setPadding(dp(room ? 2 : 20), dp(8), dp(8), dp(6));
    page.addView(bar);
    if (room) action(bar, "‹", "뒤로", this::finish).setTextSize(32);
    title = label(bar, name, room ? 18 : 25, room ? INK : theme.ink, true);
    title.setSingleLine();
    title.setEllipsize(TextUtils.TruncateAt.END);
    expand(title);
    LinearLayout search = box(true);
    searchRow = search;
    search.setVisibility(View.GONE);
    if (!room) search.setBackgroundColor(theme.topBar);
    search.setPadding(dp(12), 0, dp(10), dp(6));
    page.addView(search);
    query = new EditText(this);
    query.setHint(room ? "이 통화에서 찾기" : "이름, 번호, 통화 내용 · @이름으로 상대만 찾기");
    query.setSingleLine();
    query.setTextSize(16);
    query.setTextColor(room ? INK : theme.ink);
    query.setHintTextColor(room ? MUTED : theme.sub);
    query.setBackground(shape(room ? 0xfff2f4f7 : theme.surface, 12));
    query.setPadding(dp(12), dp(10), dp(10), dp(10));
    search.addView(query);
    expand(query);
    query.addTextChangedListener(
        new TextWatcher() {
          public void afterTextChanged(Editable e) {
            find(e.toString().trim());
          }

          public void beforeTextChanged(CharSequence s, int i, int n, int k) {}

          public void onTextChanged(CharSequence s, int i, int n, int k) {}
        });
    searchButton =
        action(
            bar,
            "",
            "검색",
            () -> {
              boolean open = search.getVisibility() != View.VISIBLE;
              search.setVisibility(open ? View.VISIBLE : View.GONE);
              android.view.inputmethod.InputMethodManager keyboard =
                  getSystemService(android.view.inputmethod.InputMethodManager.class);
              if (open) {
                query.requestFocus();
                keyboard.showSoftInput(
                    query, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
              } else {
                query.setText("");
                keyboard.hideSoftInputFromWindow(query.getWindowToken(), 0);
              }
            });
    searchButton.setCompoundDrawablesWithIntrinsicBounds(0, android.R.drawable.ic_menu_search, 0, 0);
    searchButton.setCompoundDrawableTintList(
        android.content.res.ColorStateList.valueOf(room ? INK : theme.ink));
    searchButton.setTextColor(room ? INK : theme.ink);
    searchButton.setPadding(0, dp(8), 0, 0);
    list = new ListView(this);
    if (!room) list.setBackgroundColor(theme.bg);
    list.setDivider(null);
    list.setPadding(0, dp(5), 0, dp(16));
    list.setClipToPadding(false);
    page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(page);
  }

  abstract void find(String term);

  void ui(Runnable r) {
    runOnUiThread(
        () -> {
          if (!isDestroyed() && !isFinishing()) r.run();
        });
  }

  void toast(String s) {
    ui(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show());
  }

  protected void onDestroy() {
    profiles.close();
    worker.shutdownNow();
    super.onDestroy();
  }

  abstract class Rows extends BaseAdapter {
    public Object getItem(int i) {
      return i;
    }

    public long getItemId(int i) {
      return i;
    }
  }
}

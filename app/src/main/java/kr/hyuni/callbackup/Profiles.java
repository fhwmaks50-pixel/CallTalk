package kr.hyuni.callbackup;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.*;
import android.provider.ContactsContract;
import android.provider.ContactsContract.Contacts;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;

final class Profiles {
  static final int PICK = 771, CONTACTS = 772;
  static final String PENDING = "profile.pending";
  private static final ExecutorService IO = Executors.newSingleThreadExecutor();
  private static final Set<Profiles> ACTIVE = Collections.newSetFromMap(new WeakHashMap<>());
  private final ChatBase screen;
  private final ContentResolver resolver;
  private final PortraitStore store;
  private final Map<String, List<WeakReference<ImageView>>> waiting = new HashMap<>();
  private final LruCache<String, Optional<Bitmap>> cache = new LruCache<>(48);
  private volatile int generation;
  String pending;
  // Tapping an avatar filters the call list to that partner; photo picking lives in ≡ → 프로필 사진 변경.
  java.util.function.Consumer<String> onAvatarClick;

  Profiles(ChatBase screen) {
    this.screen = screen;
    resolver = screen.getContentResolver();
    store = new PortraitStore(screen.getFilesDir());
    ACTIVE.add(this);
  }

  static boolean allowed(Context c) {
    return c.checkSelfPermission(Manifest.permission.READ_CONTACTS)
        == PackageManager.PERMISSION_GRANTED;
  }

  static void request(Activity a) {
    a.getSharedPreferences("vault", 0).edit().putBoolean("profileAsked", true).apply();
    a.requestPermissions(new String[] {Manifest.permission.READ_CONTACTS}, CONTACTS);
  }

  void offer() {
    if (!allowed(screen)
        && !screen.getSharedPreferences("vault", 0).getBoolean("profileAsked", false)
        && screen.hasWindowFocus()) request(screen);
  }

  void refresh() {
    generation++;
    cache.evictAll();
    waiting.clear();
    // 연락처가 바뀌었을 수 있으니 AI 이름 표시에 쓰는 연락처 번호 캐시도 다시 읽게 한다.
    AliasStore.clearContactsMemo();
    AliasStore.preload(screen, () -> {
      if (screen.list != null) screen.list.invalidateViews();
    });
    if (screen.list != null) screen.list.invalidateViews();
  }

  void close() {
    ACTIVE.remove(this);
    generation++;
    waiting.clear();
    cache.evictAll();
  }

  void add(LinearLayout row, String name, int size) {
    ProfileKey who = new ProfileKey(name);
    ImageView image = new ImageView(screen);
    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
    image.setBackground(screen.shape(who.color(), size / 2));
    image.setClipToOutline(true);
    image.setImageResource(R.drawable.profile_person);
    image.setContentDescription(name + " 님의 통화만 보기");
    image.setOnClickListener(
        v -> {
          if (onAvatarClick != null) onAvatarClick.accept(name);
        });
    image.setFocusable(false);
    row.addView(image, new LinearLayout.LayoutParams(screen.dp(size), screen.dp(size)));
    Optional<Bitmap> hit = cache.get(who.key);
    if (hit != null) {
      hit.ifPresent(image::setImageBitmap);
      return;
    }
    List<WeakReference<ImageView>> views = waiting.computeIfAbsent(who.key, k -> new ArrayList<>());
    views.add(new WeakReference<>(image));
    if (views.size() > 1) return;
    int ticket = generation;
    IO.execute(
        () -> {
          if (ticket != generation) return;
          Bitmap result = load(who);
          screen.ui(
              () -> {
                if (ticket != generation) return;
                waiting.remove(who.key);
                cache.put(who.key, Optional.ofNullable(result));
                if (result != null)
                  for (WeakReference<ImageView> ref : views) {
                    ImageView target = ref.get();
                    if (target != null) target.setImageBitmap(result);
                  }
              });
        });
  }

  private void pick(ProfileKey who) {
    pending = who.display;
    try {
      screen.startActivityForResult(
          new Intent(Intent.ACTION_GET_CONTENT)
              .setType("image/*")
              .addCategory(Intent.CATEGORY_OPENABLE),
          PICK);
    } catch (ActivityNotFoundException e) {
      pending = null;
      screen.toast("사진 선택 앱을 찾을 수 없어요");
    }
  }

  // Used by the room menu: pick or reset a custom photo for the current call partner.
  void pickFor(String name) {
    pick(new ProfileKey(name));
  }

  void resetFor(String name) {
    reset(new ProfileKey(name));
  }

  void picked(int result, Intent intent) {
    String name = pending;
    pending = null;
    if (result != Activity.RESULT_OK || name == null || intent == null || intent.getData() == null)
      return;
    Uri uri = intent.getData();
    if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
      screen.toast("사진 선택기에서 이미지를 선택해 주세요");
      return;
    }
    update(new ProfileKey(name), uri);
  }

  private void reset(ProfileKey who) {
    new AlertDialog.Builder(screen)
        .setTitle("기본 프사로 되돌리기")
        .setMessage(who.display + "에 직접 지정한 사진을 지우고 연락처 사진이나 기본 아이콘을 표시할까요?")
        .setNegativeButton("취소", null)
        .setPositiveButton("되돌리기", (d, i) -> update(who, null))
        .show();
  }

  private void update(ProfileKey who, Uri uri) {
    IO.execute(
        () -> {
          try {
            if (uri == null) store.reset(who);
            else {
              Bitmap photo = decode(uri, 384);
              store.replace(who, out -> photo.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
            new Handler(Looper.getMainLooper())
                .post(
                    () -> {
                      for (Profiles p : new ArrayList<>(ACTIVE)) p.refresh();
                    });
          } catch (Exception | OutOfMemoryError e) {
            screen.toast("사진을 변경할 수 없어요. 기존 사진은 유지됩니다.");
          }
        });
  }

  private Bitmap load(ProfileKey who) {
    try {
      File file = store.file(who);
      if (file.isFile()) {
        Bitmap override = BitmapFactory.decodeFile(file.getPath());
        if (override != null) return override;
      }
      if (!allowed(screen)) return null;
      boolean phone = !who.number.isEmpty();
      Uri lookup =
          phone
              ? Uri.withAppendedPath(
                  ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(who.number))
              : Contacts.CONTENT_URI;
      String idColumn = phone ? ContactsContract.PhoneLookup.CONTACT_ID : Contacts._ID;
      String[] cols = {idColumn, Contacts.PHOTO_URI, Contacts.PHOTO_THUMBNAIL_URI};
      String full = null, thumb = null;
      long match = -1;
      try (Cursor rows =
          resolver.query(
              lookup,
              cols,
              phone ? null : Contacts.DISPLAY_NAME_PRIMARY + " = ? COLLATE NOCASE",
              phone ? null : new String[] {who.display},
              null)) {
        if (rows == null) return null;
        while (rows.moveToNext()) {
          long id = rows.getLong(0);
          if (match != -1 && match != id) return null;
          match = id;
          full = rows.getString(1);
          thumb = rows.getString(2);
        }
      }
      for (String path : new String[] {full, thumb})
        if (path != null && !path.isEmpty()) {
          try {
            return decode(Uri.parse(path), 192);
          } catch (Exception ignored) {
          }
        }
    } catch (Exception | OutOfMemoryError ignored) {
    }
    return null;
  }

  private InputStream open(Uri uri) throws IOException {
    InputStream in = resolver.openInputStream(uri);
    if (in == null) throw new IOException();
    return in;
  }

  private Bitmap decode(Uri uri, int side) throws IOException {
    BitmapFactory.Options opt = new BitmapFactory.Options();
    opt.inJustDecodeBounds = true;
    try (InputStream in = open(uri)) {
      BitmapFactory.decodeStream(in, null, opt);
    }
    if (opt.outWidth <= 0 || opt.outHeight <= 0) throw new IOException("image");
    opt.inSampleSize = 1;
    while (Math.max(opt.outWidth, opt.outHeight) / opt.inSampleSize > 2 * side)
      opt.inSampleSize *= 2;
    opt.inJustDecodeBounds = false;
    int orientation = 1;
    try (InputStream in = open(uri)) {
      orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
    } catch (IOException | RuntimeException ignored) {
    }
    Bitmap src;
    try (InputStream in = open(uri)) {
      src = BitmapFactory.decodeStream(in, null, opt);
    }
    if (src == null) throw new IOException("image");
    int w = src.getWidth(), h = src.getHeight(), edge = Math.min(w, h);
    Matrix m = new Matrix();
    switch (orientation) {
      case 2:
        m.setScale(-1, 1);
        break;
      case 3:
        m.setRotate(180);
        break;
      case 4:
        m.setScale(1, -1);
        break;
      case 5:
        m.setRotate(90);
        m.postScale(-1, 1);
        break;
      case 6:
        m.setRotate(90);
        break;
      case 7:
        m.setRotate(-90);
        m.postScale(-1, 1);
        break;
      case 8:
        m.setRotate(-90);
        break;
    }
    Bitmap square = Bitmap.createBitmap(src, (w - edge) / 2, (h - edge) / 2, edge, edge, m, true);
    int n = Math.min(edge, side);
    return Bitmap.createScaledBitmap(square, n, n, true);
  }
}

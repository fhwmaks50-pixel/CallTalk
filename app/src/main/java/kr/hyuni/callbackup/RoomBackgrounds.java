package kr.hyuni.callbackup;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.*;

// Per-caller chat-room backgrounds: solid presets or one photo kept inside app storage.
final class RoomBackgrounds {
  static final int DEFAULT = 0xffbacee0;
  // v2.11: 다크 프리셋을 더 깊은 차콜(#121417)로 바꿈. 예전 다크(#262b33)를 골라 둔 톡방도
  // 계속 다크로 인식하도록 LEGACY_DARK를 함께 본다.
  static final int DARK = 0xff121417, LEGACY_DARK = 0xff262b33;
  static final int[] PRESETS = {
    DEFAULT, 0xfffff4dc, 0xffffe3ec, 0xffdff3e8, 0xffe6e0f8, DARK
  };
  static final String[] NAMES = {"기본 하늘색", "크림", "연핑크", "민트", "라벤더", "다크"};
  static final int DARK_INDEX = 5;
  private static final String PHOTO = "photo", COLOR = "color:";
  private final SharedPreferences prefs;
  private final PortraitStore store;

  RoomBackgrounds(Context c) {
    prefs = c.getSharedPreferences("vault", 0);
    store = new PortraitStore(c.getFilesDir(), "backgrounds");
  }

  static String key(ProfileKey who) {
    return "roomBg:" + who.key;
  }

  boolean isPhoto(ProfileKey who) {
    return PHOTO.equals(prefs.getString(key(who), "")) && store.file(who).isFile();
  }

  File photo(ProfileKey who) {
    return store.file(who);
  }

  int color(ProfileKey who) {
    String v = prefs.getString(key(who), "");
    if (v.startsWith(COLOR)) {
      try {
        return normalizeColor((int) Long.parseLong(v.substring(COLOR.length()), 16));
      } catch (NumberFormatException ignored) {
      }
    }
    return DEFAULT;
  }

  void setColor(ProfileKey who, int color) {
    prefs.edit().putString(key(who), COLOR + Integer.toHexString(color)).commit();
    try {
      store.reset(who);
    } catch (IOException ignored) {
    }
  }

  void savePhoto(ProfileKey who, Bitmap bitmap) throws IOException {
    store.replace(who, out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out));
    if (!prefs.edit().putString(key(who), PHOTO).commit()) throw new IOException("prefs");
  }

  void reset(ProfileKey who) {
    prefs.edit().remove(key(who)).commit();
    try {
      store.reset(who);
    } catch (IOException ignored) {
    }
  }

  // 알파를 뺀 RGB 휘도로 다크 여부를 판단한다(순수 자바라 단위 테스트에서도 돌아간다).
  static boolean dark(int color) {
    int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
    double luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0;
    return luminance < 0.45;
  }

  static boolean isDarkPreset(int color) {
    return color == DARK || color == LEGACY_DARK;
  }

  // 예전에 저장한 다크(#262b33)는 새 다크 프리셋(#121417)으로 읽어 준다.
  static int normalizeColor(int color) {
    return color == LEGACY_DARK ? DARK : color;
  }

  // Keeps the whole photo, rotates by EXIF and scales it down to maxSide for room backgrounds.
  static Bitmap decode(Context c, Uri uri, int maxSide) throws IOException {
    ContentResolver resolver = c.getContentResolver();
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    try (InputStream in = resolver.openInputStream(uri)) {
      if (in == null) throw new IOException("image");
      BitmapFactory.decodeStream(in, null, bounds);
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("image");
    BitmapFactory.Options opt = new BitmapFactory.Options();
    opt.inSampleSize = 1;
    while (Math.max(bounds.outWidth, bounds.outHeight) / opt.inSampleSize > 2 * maxSide)
      opt.inSampleSize *= 2;
    opt.inJustDecodeBounds = false;
    int orientation = 1;
    try (InputStream in = resolver.openInputStream(uri)) {
      if (in != null)
        orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
    } catch (Exception ignored) {
    }
    Bitmap src;
    try (InputStream in = resolver.openInputStream(uri)) {
      if (in == null) throw new IOException("image");
      src = BitmapFactory.decodeStream(in, null, opt);
    }
    if (src == null) throw new IOException("image");
    int w = src.getWidth(), h = src.getHeight();
    int side = Math.max(w, h);
    if (side > maxSide) {
      float scale = (float) maxSide / side;
      int nw = Math.max(1, Math.round(w * scale)), nh = Math.max(1, Math.round(h * scale));
      Bitmap scaled = Bitmap.createScaledBitmap(src, nw, nh, true);
      if (scaled != src) src.recycle();
      src = scaled;
      w = nw;
      h = nh;
    }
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
      default:
        break;
    }
    if (m.isIdentity()) return src;
    Bitmap out = Bitmap.createBitmap(src, 0, 0, w, h, m, true);
    if (out != src) src.recycle();
    return out;
  }

  // Draws the photo across the whole room like ImageView CENTER_CROP without an extra view.
  static final class Cover extends Drawable {
    private final Bitmap bitmap;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect(), dst = new Rect();

    Cover(Bitmap bitmap) {
      this.bitmap = bitmap;
    }

    @Override
    public void draw(Canvas canvas) {
      Rect bounds = getBounds();
      if (bitmap == null || bounds.isEmpty()) return;
      float bw = bitmap.getWidth(), bh = bitmap.getHeight();
      float scale = Math.max(bounds.width() / bw, bounds.height() / bh);
      float sw = bounds.width() / scale, sh = bounds.height() / scale;
      float left = (bw - sw) / 2f, top = (bh - sh) / 2f;
      src.set(Math.round(left), Math.round(top), Math.round(left + sw), Math.round(top + sh));
      dst.set(bounds);
      canvas.drawBitmap(bitmap, src, dst, paint);
    }

    @Override
    public void setAlpha(int alpha) {}

    @Override
    public void setColorFilter(ColorFilter filter) {}

    @Override
    public int getOpacity() {
      return PixelFormat.OPAQUE;
    }
  }
}

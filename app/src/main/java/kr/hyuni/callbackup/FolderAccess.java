package kr.hyuni.callbackup;

import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import java.io.File;

final class FolderAccess {
  static boolean needsWrite(int sdk, boolean granted) { return sdk < 30 && !granted; }

  static boolean readable(Iterable<String> paths) {
    for (String path : paths) {
      File folder = new File(path);
      if (folder.isDirectory() && folder.canRead() && folder.canExecute()) return true;
    }
    return false;
  }

  static boolean ready(Vault v) {
    int sdk = Build.VERSION.SDK_INT;
    String read = sdk >= 33 ? "android.permission.READ_MEDIA_AUDIO" : "android.permission.READ_EXTERNAL_STORAGE";
    if (v.c.checkSelfPermission(read) != PackageManager.PERMISSION_GRANTED) return false;
    if (sdk >= 30 && !Environment.isExternalStorageManager()) return false;
    if (needsWrite(sdk, v.c.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE")
        == PackageManager.PERMISSION_GRANTED)) return false;
    return readable(v.roots());
  }
}

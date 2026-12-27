package kr.hyuni.callbackup;

import java.io.File;

final class FileLocks {
  private final Object[] locks = new Object[128];

  FileLocks() {
    for (int i = 0; i < locks.length; i++) locks[i] = new Object();
  }

  Object forFile(File file) {
    return locks[file.getAbsolutePath().hashCode() & (locks.length - 1)];
  }
}

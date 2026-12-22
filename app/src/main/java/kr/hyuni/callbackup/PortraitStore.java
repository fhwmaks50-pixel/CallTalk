package kr.hyuni.callbackup;

import java.io.*;
import java.nio.file.*;

final class PortraitStore {
  private final File root;

  PortraitStore(File privateFiles) {
    this(privateFiles, "profiles");
  }

  PortraitStore(File privateFiles, String folder) {
    root = new File(privateFiles, folder);
  }

  File file(ProfileKey key) {
    return new File(root, key.filename());
  }

  interface Writer {
    boolean write(OutputStream out) throws IOException;
  }

  void replace(ProfileKey key, Writer writer) throws IOException {
    Files.createDirectories(root.toPath());
    File part = File.createTempFile("profile-", ".part", root);
    try {
      try (FileOutputStream out = new FileOutputStream(part)) {
        if (!writer.write(out) || out.getChannel().size() == 0) throw new IOException("image");
        out.getFD().sync();
      }
      Files.move(
          part.toPath(),
          file(key).toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } finally {
      part.delete();
    }
  }

  void reset(ProfileKey key) throws IOException {
    Files.deleteIfExists(file(key).toPath());
  }
}

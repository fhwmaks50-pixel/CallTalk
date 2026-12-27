package kr.hyuni.callbackup;

import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;

// The same checks are exercised by the host tests and by the Android worker.
final class Archive {
  record Remote(String id, String name, String parent, long size, String digest, boolean live) {}

  record Proof(
      String id, String name, String parent, long size, long modified, String digest, long since) {
    boolean valid(Remote r) {
      return r != null
          && r.live
          && name.equals(r.name)
          && parent.equals(r.parent)
          && Rules.verified(id, r.id, size, r.size, digest, r.digest);
    }

    boolean unchanged(File f) {
      return f.isFile()
          && !Files.isSymbolicLink(f.toPath())
          && f.canRead()
          && name.equals(f.getName())
          && f.length() == size
          && f.lastModified() == modified;
    }
  }

  interface Lookup {
    Remote get(String id) throws Exception;
  }

  static String hash(File f, BooleanSupplier active) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
      byte[] b = new byte[131072];
      int n;
      while ((n = in.read(b)) != -1) {
        if (!active.getAsBoolean()) throw new InterruptedIOException();
        md.update(b, 0, n);
      }
    }
    StringBuilder out = new StringBuilder();
    for (byte x : md.digest()) out.append(Integer.toHexString(256 + (x & 255)).substring(1));
    return out.toString();
  }

  static String match(
      List<Remote> items, String name, String parent, long size, String hash, String preferred)
      throws IOException {
    String found = null;
    boolean unknown = false;
    for (Remote r : items) {
      if (!r.live || !name.equals(r.name) || !parent.equals(r.parent) || r.size != size) continue;
      if (!r.digest.matches("[0-9a-fA-F]{64}")) {
        unknown = true;
        continue;
      }
      if (hash.equalsIgnoreCase(r.digest)) {
        found = r.id;
        if (found.equals(preferred)) return found;
      }
    }
    if (found == null && unknown) throw new IOException("hash");
    return found;
  }

  static boolean remove(
      File f, Proof proof, int policy, int days, long now, Lookup lookup, BooleanSupplier permitted)
      throws Exception {
    if (!Rules.due(policy, days, proof.since, now)
        || !permitted.getAsBoolean()
        || !proof.unchanged(f)
        || !f.getCanonicalFile().equals(f)) return false;
    if (!proof.valid(lookup.get(proof.id))) return false;
    if (!proof.digest.equals(hash(f, permitted))
        || !proof.unchanged(f)
        || !f.getCanonicalFile().equals(f)
        || !permitted.getAsBoolean()) return false;
    synchronized (Recordings.INDEX_LOCK) {
      return permitted.getAsBoolean() && proof.unchanged(f) && f.delete();
    }
  }
}

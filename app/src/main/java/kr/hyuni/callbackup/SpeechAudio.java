package kr.hyuni.callbackup;

import android.media.*;
import java.io.*;
import java.nio.*;
import java.util.concurrent.TimeUnit;

final class SpeechAudio {
  // For AMR and other containers not accepted directly, decode a private temporary copy.
  static void decode(File source, File out) throws Exception {
    MediaExtractor ex = new MediaExtractor();
    MediaCodec codec = null;
    try (RandomAccessFile w = new RandomAccessFile(out, "rw")) {
      w.setLength(0);
      w.seek(44);
      ex.setDataSource(source.getPath());
      MediaFormat fmt = null;
      for (int i = 0; i < ex.getTrackCount(); i++) {
        MediaFormat t = ex.getTrackFormat(i);
        if (t.getString(MediaFormat.KEY_MIME).startsWith("audio/")) {
          fmt = t;
          ex.selectTrack(i);
          break;
        }
      }
      if (fmt == null) throw new IOException("audio");
      codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
      codec.configure(fmt, null, null, 0);
      codec.start();
      boolean end = false;
      MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
      while (true) {
        if (System.nanoTime() > until || Thread.currentThread().isInterrupted())
          throw new IOException("timeout");
        if (!end) {
          int i = codec.dequeueInputBuffer(10000);
          if (i >= 0) {
            ByteBuffer b = codec.getInputBuffer(i);
            b.clear();
            int n = ex.readSampleData(b, 0);
            if (n < 0) {
              codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
              end = true;
            } else {
              codec.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
              ex.advance();
            }
          }
        }
        int j = codec.dequeueOutputBuffer(info, 10000);
        if (j < 0) continue;
        if (info.size > 0) {
          ByteBuffer pcm = codec.getOutputBuffer(j);
          pcm.position(info.offset);
          pcm.limit(info.offset + info.size);
          if (w.length() + info.size > 25000000) throw new IOException("limit");
          while (pcm.hasRemaining()) w.getChannel().write(pcm);
        }
        codec.releaseOutputBuffer(j, false);
        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
      }
      MediaFormat result = codec.getOutputFormat();
      if (result.containsKey(MediaFormat.KEY_PCM_ENCODING)
          && result.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT)
        throw new IOException("pcm");
      int n = (int) w.length() - 44,
          rate = result.getInteger(MediaFormat.KEY_SAMPLE_RATE),
          ch = result.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
      if (n <= 0 || n > 24999956) throw new IOException("limit");
      ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
      h.putInt(0x46464952)
          .putInt(n + 36)
          .putInt(0x45564157)
          .putInt(0x20746d66)
          .putInt(16)
          .putShort((short) 1)
          .putShort((short) ch)
          .putInt(rate)
          .putInt(rate * ch * 2)
          .putShort((short) (ch * 2))
          .putShort((short) 16)
          .putInt(0x61746164)
          .putInt(n);
      w.seek(0);
      w.write(h.array());
    } finally {
      ex.release();
      if (codec != null) codec.release();
    }
  }
}

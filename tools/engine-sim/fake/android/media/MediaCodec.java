package android.media;
import java.nio.ByteBuffer; import android.view.Surface; import android.media.MediaCrypto;
public final class MediaCodec { public static final int BUFFER_FLAG_END_OF_STREAM=4, INFO_OUTPUT_FORMAT_CHANGED=-2;
 public static MediaCodec createDecoderByType(String t) throws java.io.IOException { return null; } public void configure(MediaFormat f, Surface s, MediaCrypto c, int flags) {} public void start() {} public void stop() {} public void release() {}
 public int dequeueInputBuffer(long t) { return 0; } public ByteBuffer getInputBuffer(int i) { return null; } public void queueInputBuffer(int i, int off, int size, long pts, int flags) {}
 public int dequeueOutputBuffer(BufferInfo info, long t) { return 0; } public ByteBuffer getOutputBuffer(int i) { return null; } public void releaseOutputBuffer(int i, boolean r) {} public MediaFormat getOutputFormat() { return null; }
 public static final class BufferInfo { public int offset, size, flags; public long presentationTimeUs; } }

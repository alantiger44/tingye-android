package android.media;
import java.nio.ByteBuffer; public final class MediaExtractor { public void setDataSource(String p) throws java.io.IOException {} public int getTrackCount() { return 0; } public MediaFormat getTrackFormat(int i) { return null; }
 public void selectTrack(int i) {} public int readSampleData(ByteBuffer b, int off) { return 0; } public long getSampleTime() { return 0; } public boolean advance() { return true; } public void release() {} }

package android.speech.tts;
public interface SynthesisCallback { int getMaxBufferSize(); int start(int rate, int fmt, int ch); int audioAvailable(byte[] b, int off, int len); int done(); void error(); void error(int code); boolean hasStarted(); boolean hasFinished(); }

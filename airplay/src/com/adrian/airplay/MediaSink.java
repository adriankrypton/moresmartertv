package com.adrian.airplay;

/** Receives decrypted media from the network side. */
interface MediaSink {
    void onVideoConfig(byte[] sps, byte[] pps, int width, int height);
    /**
     * One access unit in Annex-B format (start codes): the first {@code length} bytes of a
     * buffer that is reused for the next frame, so it must be consumed before returning.
     */
    void onVideoFrame(byte[] annexB, int length);
    void onAudioFormat(int compressionType, int samplesPerFrame);
    void onAudioFrame(byte[] frame, int length);
    void onAudioFlush();
}

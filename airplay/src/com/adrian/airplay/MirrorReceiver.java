package com.adrian.airplay;

import android.util.Log;

import com.github.serezhka.jap2lib.AirPlay;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** TCP mirroring data stream: 128-byte header + payload (H.264, AES-CTR encrypted). */
final class MirrorReceiver {
    private final AirPlay airPlay;
    private final MediaSink sink;
    private final ServerSocket server;
    private volatile Socket socket;
    private volatile boolean closed;

    private final java.net.InetAddress peer;

    /** Frame rate this session was offered, for the link meter. */
    private final int fps;

    MirrorReceiver(AirPlay airPlay, MediaSink sink, java.net.InetAddress peer, int fps) throws IOException {
        this.peer = peer;
        this.fps = fps;
        this.airPlay = airPlay;
        this.sink = sink;
        this.server = new ServerSocket(0);
    }

    int port() { return server.getLocalPort(); }

    void start() {
        new Thread(this::run, "mirror-rx").start();
    }

    void close() {
        closed = true;
        try { server.close(); } catch (Exception ignored) { }
        try { if (socket != null) socket.close(); } catch (Exception ignored) { }
    }

    private void run() {
        // Network to decoder is the latency-critical path: run it like display work
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        try {
            // Only the device that set up the session may feed the decoder
            Socket s;
            while (true) {
                s = server.accept();
                if (peer == null || peer.equals(s.getInetAddress())) break;
                Log.w(RtspServer.TAG, "mirror connection from foreign host " + s.getInetAddress());
                s.close();
            }
            socket = s;
            socket.setReceiveBufferSize(1 << 20);
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(socket.getInputStream(), 64 << 10));
            byte[] header = new byte[128];
            ByteBuffer hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            // One buffer for all frames (grown when needed): no garbage per frame, no GC stutter
            byte[] payload = new byte[256 << 10];
            int frames = 0;
            LinkQuality.Meter meter = new LinkQuality.Meter(fps);
            while (!closed) {
                in.readFully(header);
                int size = hb.getInt(0);
                int type = hb.getShort(4) & 0xff;
                // Bytes 8-15: capture time as 32.32 fixed-point NTP seconds (sender clock)
                if (type == 0) {
                    long ntp = hb.getLong(8);
                    long secs = ntp >>> 32, frac = ntp & 0xFFFFFFFFL;
                    meter.onFrame(secs * 1_000_000L + ((frac * 1_000_000L) >>> 32));
                }
                // Matches the decoder's KEY_MAX_INPUT_SIZE in Player
                if (size < 0 || size > 4 << 20) throw new IOException("bad payload size " + size);
                if (size > payload.length) payload = new byte[Math.max(size, payload.length * 2)];
                in.readFully(payload, 0, size);
                if (type == 0) {
                    airPlay.decryptVideo(payload, size);
                    if (toAnnexB(payload, size)) {
                        sink.onVideoFrame(payload, size);
                        if (++frames == 1) Log.i(RtspServer.TAG, "first video frame");
                    } else {
                        Log.w(RtspServer.TAG, "dropped undecryptable frame");
                    }
                } else if (type == 1) {
                    int w = (int) hb.getFloat(56), h = (int) hb.getFloat(60);
                    codecConfig(java.util.Arrays.copyOf(payload, size), w, h);
                }
            }
        } catch (Exception e) {
            if (!closed) Log.i(RtspServer.TAG, "mirror stream ended: " + e);
        } finally {
            close();
        }
    }

    /** avcC record -> SPS + PPS. */
    private void codecConfig(byte[] p, int w, int h) {
        int spsLen = ((p[6] & 0xff) << 8) | (p[7] & 0xff);
        byte[] sps = new byte[spsLen];
        System.arraycopy(p, 8, sps, 0, spsLen);
        int o = 8 + spsLen + 1;
        int ppsLen = ((p[o] & 0xff) << 8) | (p[o + 1] & 0xff);
        byte[] pps = new byte[ppsLen];
        System.arraycopy(p, o + 2, pps, 0, ppsLen);
        Log.i(RtspServer.TAG, "codec config " + w + "x" + h);
        sink.onVideoConfig(sps, pps, w, h);
    }

    /** Replaces the 4-byte NAL length prefixes with start codes in place. */
    private static boolean toAnnexB(byte[] p, int len) {
        int i = 0;
        while (i + 4 <= len) {
            int n = ((p[i] & 0xff) << 24) | ((p[i + 1] & 0xff) << 16) | ((p[i + 2] & 0xff) << 8) | (p[i + 3] & 0xff);
            if (n <= 0 || i + 4 + n > len) return false;
            p[i] = 0; p[i + 1] = 0; p[i + 2] = 0; p[i + 3] = 1;
            i += 4 + n;
        }
        return i == len;
    }
}

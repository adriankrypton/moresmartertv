package com.adrian.airplay;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Chooses the frame rate the receiver offers (maxFPS in /info). AirPlay fixes the rate when a
 * session starts, so a poor link detected during mirroring takes effect at the next connect:
 * 60 fps normally, 30 fps for the one session after a session that suffered, then 60 again.
 */
final class LinkQuality {
    static final int FAST = 60, SLOW = 30;
    private static SharedPreferences prefs;

    private LinkQuality() { }

    static void init(Context c) {
        prefs = c.getApplicationContext().getSharedPreferences("airplay", Context.MODE_PRIVATE);
    }

    /** Rate to offer now (read by /info, which the sender queries before each session). */
    static int maxFps() {
        return prefs != null && prefs.getBoolean("slowNext", false) ? SLOW : FAST;
    }

    /**
     * A mirroring session begins with the rate offered so far. A 30 fps fallback is used up by
     * this, so the connection after it tries 60 fps again.
     */
    static synchronized int sessionStarted() {
        int fps = maxFps();
        if (fps == SLOW) {
            prefs.edit().remove("slowNext").apply();
            Log.i(RtspServer.TAG, "link: this session runs at 30 fps, the next one tries 60 again");
        }
        return fps;
    }

    static void markSlow(String why) {
        if (prefs == null) return;
        prefs.edit().putBoolean("slowNext", true).apply();
        Log.i(RtspServer.TAG, "link: poor (" + why + "), offering 30 fps for the next connection");
    }

    /**
     * Per-session meter fed with every video frame. The sender stamps each frame with its
     * capture time; arrival minus that stamp is the one-way delay plus an unknown but constant
     * clock offset, so the delay above the session minimum is how late the network delivered it.
     */
    static final class Meter {
        private static final long LATE_US = 150_000, WINDOW_US = 5_000_000;
        // Baseline = minimum over this and the previous window (~10 s), not the whole session:
        // the two clocks drift slightly apart, which would otherwise look like growing delay
        private long prevMin = Long.MAX_VALUE, winMin = Long.MAX_VALUE, windowStart;
        private int frames, late, badWindows;
        private long maxLate;
        private final int sessionFps;
        private boolean reported;

        Meter(int sessionFps) { this.sessionFps = sessionFps; }

        void onFrame(long senderTimeUs) {
            if (senderTimeUs <= 0) return; // no usable stamp: nothing to judge
            long now = System.nanoTime() / 1000;
            long d = now - senderTimeUs;
            if (d < winMin) winMin = d;
            long rel = d - Math.min(prevMin, winMin);
            frames++;
            if (rel > LATE_US) late++;
            if (rel > maxLate) maxLate = rel;
            if (windowStart == 0) windowStart = now;
            if (now - windowStart >= WINDOW_US) {
                boolean bad = frames > 20 && late * 10 > frames;
                Log.i(RtspServer.TAG, "link: " + frames + " frames, " + late + " late (>150 ms), max "
                        + maxLate / 1000 + " ms, offered " + sessionFps + " fps" + (bad ? "  -> poor" : ""));
                badWindows = bad ? badWindows + 1 : 0;
                // Two poor windows in a row (10 s) at 60 fps: step down for the next session
                if (badWindows >= 2 && sessionFps == FAST && !reported) {
                    reported = true;
                    markSlow(late + "/" + frames + " frames late");
                }
                frames = late = 0;
                maxLate = 0;
                prevMin = winMin;
                winMin = Long.MAX_VALUE;
                windowStart = now;
            }
        }
    }
}

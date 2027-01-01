package com.loomis.stream;

import android.view.Surface;

interface IShellService {
    // Fixed transaction code Shizuku uses to destroy the service.
    void destroy() = 16777114;

    int createDisplay(String name, int width, int height, int dpi, in Surface surface) = 1;
    void resizeDisplay(int displayId, int width, int height, int dpi) = 2;
    void setSurface(int displayId, in Surface surface) = 3;
    void releaseDisplay(int displayId) = 4;

    /** null on success, otherwise an error message. */
    String launch(int displayId, String component) = 5;
    /** 1: an app is on the display, 0: empty, -1: unknown. */
    int hasContent(int displayId) = 6;

    oneway void touch(int displayId, int action, float x, float y, long downTime) = 7;
    oneway void scroll(int displayId, float x, float y, float h, float v) = 8;
    oneway void key(int displayId, int action, int keyCode, int metaState) = 9;

    /** Starts/stops watching whether the system keyboard is showing on one of our virtual displays. */
    oneway void watchIme(boolean on) = 10;
    /** Display id on which the system keyboard is showing right now (0 = none); consumed on read. */
    int takeImeShownDisplay() = 11;
}

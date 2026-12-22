package com.lsfg.android.shizuku;

oneway interface IControllerCallback {
    /** Whether each stick is pressed in. */
    void onSticks(boolean l3, boolean r3);
    /** How many controllers are being watched, and what went wrong, if anything. */
    void onStatus(int controllers, String error);
}

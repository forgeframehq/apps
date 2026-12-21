/* The Android side of the port: the on-screen controls (GameActivity.java) press keys here. */
#include "win32.h"

#include <jni.h>
#include <stdio.h>
#include <unistd.h>

void input_key_hid(int usage, int down);   /* host/input.c; USB HID usage ids */
int rc_in_menu(void);                      /* host/render_rec.c */

JNIEXPORT void JNICALL Java_com_forgeframe_cricket07_GameActivity_key(JNIEnv *e, jclass c, jint usage, jboolean down) {
    (void)e; (void)c;
    input_key_hid(usage, down);
}
JNIEXPORT jboolean JNICALL Java_com_forgeframe_cricket07_GameActivity_inMenu(JNIEnv *e, jclass c) {
    (void)e; (void)c;
    return rc_in_menu() != 0;
}
/* The game reports on stderr, which Android throws away: keep it in a file the app can share. */
JNIEXPORT void JNICALL Java_com_forgeframe_cricket07_GameActivity_logTo(JNIEnv *e, jclass c, jstring path) {
    (void)c;
    const char *p = (*e)->GetStringUTFChars(e, path, NULL);
    if (freopen(p, "w", stderr)) setvbuf(stderr, NULL, _IONBF, 0);
    (*e)->ReleaseStringUTFChars(e, path, p);
}

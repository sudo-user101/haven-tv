/* JNI bridge: exposes playfair_decrypt() (GPL-3.0, from UxPlay) to Java. */
#include <jni.h>
#include <string.h>
#include "playfair/playfair.h"

JNIEXPORT jbyteArray JNICALL
Java_com_homeswitch_airplay_FairPlay_nativeDecrypt(JNIEnv *env, jclass cls, jbyteArray keymsg, jbyteArray ekey) {
    (void) cls;
    if (!keymsg || !ekey) return NULL;
    if ((*env)->GetArrayLength(env, keymsg) != 164 || (*env)->GetArrayLength(env, ekey) != 72) return NULL;
    unsigned char km[164], ek[72], out[16];
    (*env)->GetByteArrayRegion(env, keymsg, 0, 164, (jbyte *) km);
    (*env)->GetByteArrayRegion(env, ekey, 0, 72, (jbyte *) ek);
    memset(out, 0, sizeof(out));
    playfair_decrypt(km, ek, out);
    jbyteArray result = (*env)->NewByteArray(env, 16);
    if (result) (*env)->SetByteArrayRegion(env, result, 0, 16, (const jbyte *) out);
    return result;
}

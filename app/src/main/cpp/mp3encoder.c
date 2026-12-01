#include <jni.h>
#include <stdlib.h>
#include "lame.h"

/* com.example.videotoaudio.media.Mp3Encoder 의 네이티브 구현 */

JNIEXPORT jlong JNICALL
Java_com_example_videotoaudio_media_Mp3Encoder_nativeInit(JNIEnv *env, jclass clazz,
        jint sampleRate, jint channels, jint bitrateKbps) {
    lame_global_flags *gf = lame_init();
    if (!gf) return 0;
    lame_set_in_samplerate(gf, sampleRate);
    lame_set_num_channels(gf, channels);
    lame_set_mode(gf, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_VBR(gf, vbr_off);          /* CBR: 고른 비트레이트 그대로 */
    lame_set_brate(gf, bitrateKbps);
    lame_set_quality(gf, 2);            /* 0(최고)~9(최저). 2 = 고품질 */
    lame_set_bWriteVbrTag(gf, 0);
    if (lame_init_params(gf) < 0) {
        lame_close(gf);
        return 0;
    }
    return (jlong) (intptr_t) gf;
}

JNIEXPORT jint JNICALL
Java_com_example_videotoaudio_media_Mp3Encoder_nativeOutputSampleRate(JNIEnv *env, jclass clazz, jlong handle) {
    return lame_get_out_samplerate((lame_global_flags *) (intptr_t) handle);
}

/* pcm: 인터리브된 16비트 PCM, frames: 채널당 샘플 수. 반환값: out 에 쓴 바이트 수 (음수면 오류) */
JNIEXPORT jint JNICALL
Java_com_example_videotoaudio_media_Mp3Encoder_nativeEncode(JNIEnv *env, jclass clazz, jlong handle,
        jshortArray pcm, jint frames, jint channels, jbyteArray out) {
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    jsize outSize = (*env)->GetArrayLength(env, out);
    int n;
    if (channels == 1) {
        n = lame_encode_buffer(gf, in, in, frames, (unsigned char *) o, outSize);
    } else {
        n = lame_encode_buffer_interleaved(gf, in, frames, (unsigned char *) o, outSize);
    }
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT jint JNICALL
Java_com_example_videotoaudio_media_Mp3Encoder_nativeFlush(JNIEnv *env, jclass clazz, jlong handle, jbyteArray out) {
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    int n = lame_encode_flush(gf, (unsigned char *) o, (*env)->GetArrayLength(env, out));
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT void JNICALL
Java_com_example_videotoaudio_media_Mp3Encoder_nativeClose(JNIEnv *env, jclass clazz, jlong handle) {
    lame_close((lame_global_flags *) (intptr_t) handle);
}

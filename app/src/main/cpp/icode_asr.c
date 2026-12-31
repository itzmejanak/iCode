/*
 * JNI bridge to TinyASR (third_party/tinyasr): one model file, clips in, words with their times out.
 * Kotlin holds the lock: a handle is never used from two threads, nor freed in use.
 */
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include "tinyasr.h"

#define ERR_LEN 256

static void throw_io(JNIEnv *env, const char *message) {
    jclass type = (*env)->FindClass(env, "java/io/IOException");
    if (type != NULL) (*env)->ThrowNew(env, type, message[0] != '\0' ? message : "TinyASR failed");
}

/* The model at `model`, with the Silero VAD in `vad`, run by `threads`; throws IOException with the reason. */
JNIEXPORT jlong JNICALL
Java_dev_icode_mobile_data_voice_local_TinyAsrNative_load(JNIEnv *env, jclass type, jstring model, jbyteArray vad, jint threads) {
    (void)type;
    const char *path = (*env)->GetStringUTFChars(env, model, NULL);
    if (path == NULL) return 0;
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    (*env)->ReleaseStringUTFChars(env, model, path);
    struct stat info;
    void *bytes = MAP_FAILED;
    if (fd >= 0 && fstat(fd, &info) == 0 && info.st_size > 0) bytes = mmap(NULL, (size_t)info.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
    int why = errno;
    if (fd >= 0) close(fd);
    if (bytes == MAP_FAILED) {
        throw_io(env, strerror(why));
        return 0;
    }
    char err[ERR_LEN] = "";
    tinyasr_models *loaded = NULL;
    jbyte *vad_bytes = (*env)->GetByteArrayElements(env, vad, NULL);
    if (vad_bytes != NULL) {
        loaded = tinyasr_load(bytes, (size_t)info.st_size, (const uint8_t *)vad_bytes, (size_t)(*env)->GetArrayLength(env, vad), err, sizeof err);
        (*env)->ReleaseByteArrayElements(env, vad, vad_bytes, JNI_ABORT);
        if (loaded == NULL) throw_io(env, err);
        else tinyasr_set_threads(loaded, (uint32_t)threads);
    }
    munmap(bytes, (size_t)info.st_size);
    return (jlong)(intptr_t)loaded;
}

/* The model's own names for its languages. */
JNIEXPORT jobjectArray JNICALL
Java_dev_icode_mobile_data_voice_local_TinyAsrNative_languages(JNIEnv *env, jclass type, jlong handle) {
    (void)type;
    const tinyasr_models *models = (const tinyasr_models *)(intptr_t)handle;
    uint32_t count = tinyasr_lang_count(models);
    jclass text = (*env)->FindClass(env, "java/lang/String");
    jobjectArray codes = text == NULL ? NULL : (*env)->NewObjectArray(env, (jsize)count, text, NULL);
    for (uint32_t i = 0; codes != NULL && i < count; i++) {
        jstring code = (*env)->NewStringUTF(env, tinyasr_lang(models, i));
        if (code == NULL) return NULL;
        (*env)->SetObjectArrayElement(env, codes, (jsize)i, code);
        (*env)->DeleteLocalRef(env, code);
    }
    return codes;
}

/*
 * The words of `samples` (16 kHz mono) in `language`: TinyASR's JSON arrays, one a line, as UTF-8
 * bytes, for NewStringUTF takes no character beyond the basic plane. Throws IOException when the
 * model has not got the language.
 */
JNIEXPORT jbyteArray JNICALL
Java_dev_icode_mobile_data_voice_local_TinyAsrNative_transcribe(JNIEnv *env, jclass type, jlong handle, jfloatArray samples, jstring language) {
    (void)type;
    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);
    if (lang == NULL) return NULL;
    char err[ERR_LEN] = "";
    tinyasr_file *file = tinyasr_file_new((const tinyasr_models *)(intptr_t)handle, lang, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, language, lang);
    if (file == NULL) {
        throw_io(env, err);
        return NULL;
    }
    jfloat *pcm = (*env)->GetFloatArrayElements(env, samples, NULL);
    if (pcm == NULL) {
        tinyasr_file_free(file);
        return NULL;
    }
    tinyasr_file_push(file, pcm, (size_t)(*env)->GetArrayLength(env, samples));
    (*env)->ReleaseFloatArrayElements(env, samples, pcm, JNI_ABORT);
    tinyasr_file_finish(file);

    char *out = NULL;
    size_t used = 0;
    const char *piece;
    while ((piece = tinyasr_file_next(file)) != NULL) {
        size_t length = strlen(piece);
        char *grown = realloc(out, used + length + 1);
        if (grown == NULL) {
            free(out);
            tinyasr_file_free(file);
            throw_io(env, "Not enough memory");
            return NULL;
        }
        out = grown;
        memcpy(out + used, piece, length);
        out[used + length] = '\n';
        used += length + 1;
    }
    tinyasr_file_free(file);
    jbyteArray bytes = (*env)->NewByteArray(env, (jsize)used);
    if (bytes != NULL && used > 0) (*env)->SetByteArrayRegion(env, bytes, 0, (jsize)used, (const jbyte *)out);
    free(out);
    return bytes;
}

JNIEXPORT void JNICALL
Java_dev_icode_mobile_data_voice_local_TinyAsrNative_free(JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    tinyasr_free((tinyasr_models *)(intptr_t)handle);
}

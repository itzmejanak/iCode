// Runs Pipecat Smart Turn v3.2 (ONNX) on the libonnxruntime.so already shipped by sherpa-onnx,
// loaded at runtime via dlopen so the APK carries only one copy of ONNX Runtime (#80).
// Adapted from AlexanderDetkov/droid (GPL-3.0). Headers in onnxruntime/ are ONNX Runtime 1.28 (MIT).
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include "onnxruntime/onnxruntime_c_api.h"

static pthread_mutex_t ort_lock = PTHREAD_MUTEX_INITIALIZER;
static const OrtApi *ort = NULL;
static OrtEnv *ort_env = NULL;

typedef struct {
    OrtSession *session;
    OrtMemoryInfo *memory;
} TurnModel;

static int check_ort(JNIEnv *e, OrtStatus *status) {
    if (status == NULL) return 1;
    jclass io_ex = (*e)->FindClass(e, "java/io/IOException");
    if (io_ex != NULL) (*e)->ThrowNew(e, io_ex, ort->GetErrorMessage(status));
    ort->ReleaseStatus(status);
    return 0;
}

static int ensure_ort_initialized(JNIEnv *e) {
    pthread_mutex_lock(&ort_lock);
    if (ort == NULL) {
        void *lib = dlopen("libonnxruntime.so", RTLD_NOW);
        const OrtApiBase *(*base)(void) = lib ? (const OrtApiBase *(*)(void)) dlsym(lib, "OrtGetApiBase") : NULL;
        ort = base ? base()->GetApi(ORT_API_VERSION) : NULL;
        if (ort == NULL) {
            pthread_mutex_unlock(&ort_lock);
            jclass io_ex = (*e)->FindClass(e, "java/io/IOException");
            if (io_ex != NULL) (*e)->ThrowNew(e, io_ex, "onnxruntime not found");
            return 0;
        }
    }
    if (ort_env == NULL && !check_ort(e, ort->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "icode_turn", &ort_env))) {
        pthread_mutex_unlock(&ort_lock);
        return 0;
    }
    pthread_mutex_unlock(&ort_lock);
    return 1;
}

JNIEXPORT jlong JNICALL Java_dev_icode_mobile_data_voice_local_SmartTurnNative_open(
    JNIEnv *e, jclass cls, jstring path, jint threads
) {
    (void) cls;
    if (!ensure_ort_initialized(e)) return 0;

    OrtSessionOptions *options = NULL;
    if (!check_ort(e, ort->CreateSessionOptions(&options))) return 0;

    int ok = check_ort(e, ort->SetIntraOpNumThreads(options, threads))
        && check_ort(e, ort->SetInterOpNumThreads(options, 1))
        && check_ort(e, ort->SetSessionExecutionMode(options, ORT_SEQUENTIAL))
        && check_ort(e, ort->SetSessionGraphOptimizationLevel(options, ORT_ENABLE_ALL));

    OrtSession *session = NULL;
    if (ok) {
        const char *file = (*e)->GetStringUTFChars(e, path, NULL);
        ok = check_ort(e, ort->CreateSession(ort_env, file, options, &session));
        (*e)->ReleaseStringUTFChars(e, path, file);
    }
    ort->ReleaseSessionOptions(options);
    if (!ok) return 0;

    TurnModel *model = calloc(1, sizeof(TurnModel));
    if (model == NULL) {
        ort->ReleaseSession(session);
        return 0;
    }
    model->session = session;
    if (!check_ort(e, ort->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &model->memory))) {
        ort->ReleaseSession(session);
        free(model);
        return 0;
    }
    return (jlong) (intptr_t) model;
}

JNIEXPORT jfloat JNICALL Java_dev_icode_mobile_data_voice_local_SmartTurnNative_run(
    JNIEnv *e, jclass cls, jlong handle, jfloatArray features
) {
    (void) cls;
    TurnModel *model = (TurnModel *) (intptr_t) handle;
    if (model == NULL || ort == NULL) return -1.0f;

    jsize n = (*e)->GetArrayLength(e, features);
    jfloat *x = (*e)->GetFloatArrayElements(e, features, NULL);
    int64_t shape[3] = {1, 80, n / 80};
    OrtValue *in = NULL;
    OrtValue *out = NULL;
    float p = -1.0f;
    const char *in_name = "input_features";
    const char *out_name = "logits";

    if (check_ort(e, ort->CreateTensorWithDataAsOrtValue(
            model->memory, x, (size_t) n * sizeof(float), shape, 3,
            ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &in))
        && check_ort(e, ort->Run(model->session, NULL, &in_name, (const OrtValue *const *) &in, 1, &out_name, 1, &out))) {
        float *y = NULL;
        if (check_ort(e, ort->GetTensorMutableData(out, (void **) &y)) && y != NULL) p = y[0];
    }
    if (out != NULL) ort->ReleaseValue(out);
    if (in != NULL) ort->ReleaseValue(in);
    (*e)->ReleaseFloatArrayElements(e, features, x, JNI_ABORT);
    return p;
}

JNIEXPORT void JNICALL Java_dev_icode_mobile_data_voice_local_SmartTurnNative_close(
    JNIEnv *e, jclass cls, jlong handle
) {
    (void) e;
    (void) cls;
    TurnModel *model = (TurnModel *) (intptr_t) handle;
    if (model == NULL || ort == NULL) return;
    if (model->memory != NULL) ort->ReleaseMemoryInfo(model->memory);
    if (model->session != NULL) ort->ReleaseSession(model->session);
    free(model);
}

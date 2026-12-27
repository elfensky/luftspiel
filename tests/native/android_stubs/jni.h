/* Host stand-in for the JNI functions that android_raop_callbacks.c uses; the test fills the tables. */
#pragma once
#include <stdint.h>
typedef void *jobject, *jclass, *jstring, *jbyteArray;
typedef const char *jmethodID; /* the name of the method */
typedef uint8_t jboolean;
typedef int8_t jbyte;
typedef int32_t jint;
typedef int64_t jlong;
typedef float jfloat;
#define JNI_VERSION_1_6 0x00010006
#define JNI_EDETACHED (-2)
typedef const struct JNINativeInterface *JNIEnv;
typedef const struct JNIInvokeInterface *JavaVM;
struct JNINativeInterface {
    jint (*GetJavaVM)(JNIEnv *, JavaVM **);
    jboolean (*ExceptionCheck)(JNIEnv *);
    void (*ExceptionDescribe)(JNIEnv *);
    void (*ExceptionClear)(JNIEnv *);
    jobject (*NewGlobalRef)(JNIEnv *, jobject);
    void (*DeleteGlobalRef)(JNIEnv *, jobject);
    void (*DeleteLocalRef)(JNIEnv *, jobject);
    jclass (*GetObjectClass)(JNIEnv *, jobject);
    jmethodID (*GetMethodID)(JNIEnv *, jclass, const char *, const char *);
    void (*CallVoidMethod)(JNIEnv *, jobject, jmethodID, ...);
    jfloat (*CallFloatMethod)(JNIEnv *, jobject, jmethodID, ...);
    jstring (*NewStringUTF)(JNIEnv *, const char *);
    jbyteArray (*NewByteArray)(JNIEnv *, jint);
    void (*SetByteArrayRegion)(JNIEnv *, jbyteArray, jint, jint, const jbyte *);
};
struct JNIInvokeInterface {
    jint (*GetEnv)(JavaVM *, void **, jint);
    jint (*AttachCurrentThread)(JavaVM *, JNIEnv **, void *);
};

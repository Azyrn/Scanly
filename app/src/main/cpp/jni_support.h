/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// What every libqpdf JNI entry point needs: error codes, strings, and a job that can be stopped.
#pragma once

#include <jni.h>
#include <atomic>
#include <stdexcept>
#include <string>
#include <vector>

constexpr jint kOk = 0;
constexpr jint kErrUsage = -1;
constexpr jint kErrFailed = -2;
constexpr jint kErrPassword = -3;
constexpr jint kErrCancelled = -4;

// Reported verbatim to the user when an operation fails, so it must stay the message qpdf
// produced rather than a generic string.
extern thread_local std::string g_last_error;

/** Real UTF-8. GetStringUTFChars gives Java's own variant, where an emoji names no existing file. */
std::string jstringToUtf8(JNIEnv* env, jstring value);

/** NewStringUTF aborts on real UTF-8 beyond the BMP and on invalid bytes; this never does. */
jstring utf8ToJstring(JNIEnv* env, const std::string& value);

std::vector<std::string> toStrings(JNIEnv* env, jobjectArray values);

std::vector<int> toInts(JNIEnv* env, jintArray values);

/** The code for the exception being handled, with its message kept for nativeLastError. */
jint failureCode();

class QPDF;

/**
 * Call before writing [pdf]. The writer updates the trailer's /Size but never adds it, so a copy of a file
 * that had lost its trailer comes out without one, and other readers call the copy damaged as well.
 */
void completeTrailer(QPDF& pdf);

struct Cancelled : std::runtime_error {
    Cancelled() : std::runtime_error("cancelled") {}
};

/**
 * A direct buffer of two ints shared with Kotlin: [0] is set there to stop the work, [1] is the
 * progress in thousandths. Without a buffer the work simply cannot be stopped.
 */
class JobControl {
public:
    JobControl(JNIEnv* env, jobject buffer)
        : cells(buffer == nullptr ? nullptr : static_cast<int32_t*>(env->GetDirectBufferAddress(buffer))) {}

    void check() const
    {
        if (cells != nullptr && __atomic_load_n(&cells[0], __ATOMIC_RELAXED) != 0) {
            throw Cancelled();
        }
    }

    void progress(double fraction) const
    {
        check();
        if (cells != nullptr) {
            __atomic_store_n(&cells[1], static_cast<int32_t>(fraction * 1000), __ATOMIC_RELAXED);
        }
    }

private:
    int32_t* cells;
};

/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
#include "jni_support.h"

#include <qpdf/QPDF.hh>
#include <qpdf/QPDFExc.hh>
#include <qpdf/QPDFObjectHandle.hh>

thread_local std::string g_last_error;

std::string jstringToUtf8(JNIEnv* env, jstring value)
{
    std::string out;
    if (value == nullptr) {
        return out;
    }
    const jsize length = env->GetStringLength(value);
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) {
        return out;
    }
    out.reserve(static_cast<size_t>(length));
    for (jsize i = 0; i < length; ++i) {
        uint32_t c = chars[i];
        if (c >= 0xD800 && c < 0xDC00 && i + 1 < length && chars[i + 1] >= 0xDC00 && chars[i + 1] < 0xE000) {
            c = 0x10000 + ((c - 0xD800) << 10) + (chars[++i] - 0xDC00);
        }
        if (c < 0x80) {
            out += static_cast<char>(c);
        } else if (c < 0x800) {
            out += static_cast<char>(0xC0 | (c >> 6));
            out += static_cast<char>(0x80 | (c & 0x3F));
        } else if (c < 0x10000) {
            out += static_cast<char>(0xE0 | (c >> 12));
            out += static_cast<char>(0x80 | ((c >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (c & 0x3F));
        } else {
            out += static_cast<char>(0xF0 | (c >> 18));
            out += static_cast<char>(0x80 | ((c >> 12) & 0x3F));
            out += static_cast<char>(0x80 | ((c >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (c & 0x3F));
        }
    }
    env->ReleaseStringChars(value, chars);
    return out;
}

jstring utf8ToJstring(JNIEnv* env, const std::string& value)
{
    std::vector<jchar> out;
    out.reserve(value.size());
    const auto* p = reinterpret_cast<const unsigned char*>(value.data());
    const size_t n = value.size();
    for (size_t i = 0; i < n;) {
        const unsigned char lead = p[i];
        const int extra = lead < 0x80 ? 0 : (lead >> 5) == 0x6 ? 1 : (lead >> 4) == 0xE ? 2 : (lead >> 3) == 0x1E ? 3 : -1;
        uint32_t c = extra <= 0 ? lead : lead & (0x3F >> extra);
        bool valid = extra >= 0 && i + static_cast<size_t>(extra) < n;
        for (int k = 1; valid && k <= extra; ++k) {
            valid = (p[i + k] & 0xC0) == 0x80;
            c = (c << 6) | (p[i + k] & 0x3F);
        }
        if (!valid || c > 0x10FFFF) {
            out.push_back(0xFFFD);
            ++i;
            continue;
        }
        i += static_cast<size_t>(extra) + 1;
        if (c >= 0x10000) {
            out.push_back(static_cast<jchar>(0xD800 + ((c - 0x10000) >> 10)));
            out.push_back(static_cast<jchar>(0xDC00 + ((c - 0x10000) & 0x3FF)));
        } else {
            out.push_back(static_cast<jchar>(c));
        }
    }
    return env->NewString(out.data(), static_cast<jsize>(out.size()));
}

std::vector<std::string> toStrings(JNIEnv* env, jobjectArray values)
{
    const jsize count = env->GetArrayLength(values);
    std::vector<std::string> out;
    out.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto element = static_cast<jstring>(env->GetObjectArrayElement(values, i));
        out.push_back(jstringToUtf8(env, element));
        env->DeleteLocalRef(element);
    }
    return out;
}

jint failureCode()
{
    try {
        throw;
    } catch (const Cancelled&) {
        g_last_error = "cancelled";
        return kErrCancelled;
    } catch (const QPDFExc& e) {
        // By code, never by looking for "password" in the text: the text holds the file's name.
        g_last_error = e.what();
        return e.getErrorCode() == qpdf_e_password ? kErrPassword : kErrFailed;
    } catch (const std::exception& e) {
        g_last_error = e.what();
        return kErrFailed;
    }
}

void completeTrailer(QPDF& pdf)
{
    QPDFObjectHandle trailer = pdf.getTrailer();
    // Any number will do: the writer puts the real one in.
    if (!trailer.hasKey("/Size")) trailer.replaceKey("/Size", QPDFObjectHandle::newInteger(0));
}

std::vector<int> toInts(JNIEnv* env, jintArray values)
{
    std::vector<int> out(static_cast<size_t>(env->GetArrayLength(values)));
    if (!out.empty()) env->GetIntArrayRegion(values, 0, static_cast<jsize>(out.size()), out.data());
    return out;
}

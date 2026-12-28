/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// What the qpdf sources share beyond JNI: how a page is shown, and how a document is written.
#pragma once

#include "jni_support.h"

#include <functional>
#include <string>

#include <qpdf/QPDF.hh>
#include <qpdf/QPDFPageObjectHelper.hh>

/** The part of a page a viewer shows, and its turn: every "displayed" coordinate is measured in it. */
struct View {
    double left, bottom, right, top;
    int turn;
};

View viewOf(QPDFPageObjectHelper page);

/** Writes [out], locked as [lockedLike] is when given, else as [out] itself was opened. */
void write(QPDF& out, const std::string& path, QPDF* lockedLike, const JobControl& control,
           const std::function<void(int)>& onPercent);

/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.qa

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Walks the tool screens as a person does: real touches on the real app and Android's own file picker.
 * The steps come from scripts/pdfqa/screens.py, which reads the report this leaves behind; without them
 * there is nothing to do.
 */
@RunWith(AndroidJUnit4::class)
class ToolScreens {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val folder = File(app.filesDir, "pdfqa/ui").apply { mkdirs() }

    private class Item(val node: AccessibilityNodeInfo, val label: String, val box: Rect)

    @Test
    fun walk() {
        val script = InstrumentationRegistry.getArguments().getString("script")
        assumeTrue(script != null && android.os.Build.VERSION.SDK_INT >= 34)
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val cases = JSONArray(String(Base64.decode(script, Base64.DEFAULT)))
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val report = JSONObject().put("steps", JSONArray())
            val started = SystemClock.uptimeMillis()
            try {
                val steps = case.getJSONArray("steps")
                for (n in 0 until steps.length()) step(steps.getJSONArray(n), report, case.getString("id"))
                report.put("ok", true)
            } catch (e: IllegalStateException) {
                report.put("ok", false).put("error", e.message).put("screen", JSONArray(items().filter { it.node.packageName == app.packageName }.map { it.label }))
                shoot("${case.getString("id")}-failed")
            }
            report.put("ms", SystemClock.uptimeMillis() - started)
            File(folder, "${case.getString("id")}.json").writeText(report.toString())
        }
    }

    private fun step(step: JSONArray, report: JSONObject, id: String) {
        val value = step.optString(1)
        when (step.getString(0)) {
            "start" -> app.startActivity(
                Intent().setClassName(app, "com.skeler.scanely.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            "tap" -> tap(await(value, step.optLong(2, WAIT)).box)
            // Until [2] shows: a screen that is still opening can miss the first touch.
            "open" -> {
                val end = SystemClock.uptimeMillis() + WAIT
                do {
                    find(value)?.let { tap(it.box) }
                    SystemClock.sleep(SETTLE)
                } while (find(step.getString(2)) == null && SystemClock.uptimeMillis() < end)
                await(step.getString(2))
            }
            "hold" -> tap(await(value).box, HOLD)
            "see" -> report.getJSONArray("steps").put(await(value, step.optLong(2, WAIT)).label)
            "gone" -> until("$value still there") { find(value) == null }
            "seek" -> seek(value)
            "type" -> type(value, step.getString(2))
            "drag" -> drag(value.split(",").map(String::toFloat))
            "back" -> automation.performGlobalAction(BACK)
            "sleep" -> SystemClock.sleep(value.toLong())
            "shot" -> shoot("$id-$value")
            "labels" -> report.put(value, JSONArray(items().map { it.label }))
            else -> error("unknown step $step")
        }
    }

    private fun items(): List<Item> {
        // The cache keeps rows where they were before a scroll.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) automation.clearCache()
        val found = ArrayList<Item>()
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null || !node.isVisibleToUser) return
            val label = node.text?.toString().orEmpty().ifEmpty { node.contentDescription?.toString().orEmpty() }
            if (label.isNotEmpty()) found += Item(node, label, Rect().also(node::getBoundsInScreen))
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        automation.windows.filter { it.type == APPLICATION }.forEach { visit(it.root) }
        return found
    }

    private fun find(pattern: String): Item? {
        val regex = Regex(pattern)
        val found = items().filter { regex.containsMatchIn(it.label) && !it.box.isEmpty && !disabled(it.node) }
        // A screen's title can have the same words as its button.
        return found.lastOrNull { button(it.node) != null } ?: found.lastOrNull()
    }

    /** A button's label is its child, so the button itself says whether it can be pressed. */
    private fun disabled(node: AccessibilityNodeInfo): Boolean = button(node)?.isEnabled == false

    private fun button(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var at: AccessibilityNodeInfo? = node
        repeat(PARENTS) {
            if (at?.isClickable == true) return at
            at = at?.parent
        }
        return null
    }

    private fun until(what: String, timeout: Long = WAIT, met: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (!met()) {
            check(SystemClock.uptimeMillis() < end) { what }
            SystemClock.sleep(POLL)
        }
    }

    /** The item once it has stopped moving, so a tap doesn't land where it used to be. */
    private fun await(pattern: String, timeout: Long = WAIT): Item {
        var last: Item? = null
        until("no '$pattern' on screen", timeout) {
            val now = find(pattern)
            val settled = now != null && now.box == last?.box
            last = now
            settled
        }
        return checkNotNull(last)
    }

    private fun seek(pattern: String) {
        val screen = app.resources.displayMetrics
        val x = screen.widthPixels / 2f
        repeat(SCROLLS) {
            SystemClock.sleep(SETTLE)
            val item = find(pattern)
            if (item != null && item.box.bottom < screen.heightPixels * LOW) return
            drag(listOf(x, screen.heightPixels * LOW, x, screen.heightPixels * HIGH))
        }
        await(pattern)
    }

    private fun type(label: String, text: String) {
        var field: AccessibilityNodeInfo? = await(label).node
        while (field != null && !field.isEditable) field = field.parent
        checkNotNull(field) { "'$label' is not a text field" }
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) { "could not type in '$label'" }
    }

    private fun tap(box: Rect, hold: Long = TAP) {
        val at = "${box.centerX()} ${box.centerY()}"
        input("swipe $at $at $hold")
    }

    private fun drag(points: List<Float>) = input("swipe ${points.joinToString(" ") { it.toInt().toString() }} $DRAG")

    /** Android's own command: its file picker ignores touches a test makes up itself. */
    private fun input(command: String) {
        val output = automation.executeShellCommand("input $command")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
        SystemClock.sleep(SETTLE)
    }

    /** The app's own screens only: Android's photo picker shows the phone owner's pictures. */
    private fun shoot(name: String) {
        if (automation.rootInActiveWindow?.packageName != app.packageName) return
        val full = automation.takeScreenshot() ?: return
        val plain = full.copy(Bitmap.Config.ARGB_8888, false)
        val small = Bitmap.createScaledBitmap(plain, plain.width / SHRINK, plain.height / SHRINK, true)
        File(folder, "$name.png").outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 0, it) }
    }

    private companion object {
        const val BACK = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
        const val APPLICATION = android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
        const val WAIT = 10_000L
        const val POLL = 80L
        const val SETTLE = 350L
        const val TAP = 60L
        const val DRAG = 300L
        const val HOLD = 900L
        const val SCROLLS = 6
        const val PARENTS = 4
        const val LOW = 0.85f
        const val HIGH = 0.45f
        const val SHRINK = 3
    }
}
